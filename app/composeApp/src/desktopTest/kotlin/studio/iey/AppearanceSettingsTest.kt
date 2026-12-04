package studio.iey

import java.util.UUID
import androidx.compose.ui.graphics.Color
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import studio.iey.data.Quality
import studio.iey.data.PlaybackMode
import studio.iey.data.IeyRepository
import studio.iey.data.LocalIeyRepository
import kotlinx.coroutines.runBlocking
import studio.iey.navigation.PlayerState
import studio.iey.navigation.Tab
import studio.iey.theme.PlayerTool
import studio.iey.theme.LyricSize
import studio.iey.theme.ThemeMode
import studio.iey.theme.AppPalette
import studio.iey.theme.PaletteStyle
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.ambientScheme
import studio.iey.theme.AmbientPalette

class AppearanceSettingsTest {
    @Test
    fun customColorSurvivesRestartAndReselectingTheSamePreset() = withTestPreferences { node ->
        fun reopen() = PlayerState(appearanceStore = DesktopAppearanceStore(node))
        val state = reopen()
        val preset = state.appPalette
        state.useCustomColor(0x0033aa)
        val custom = reopen()
        assertTrue(custom.usingCustom)
        assertEquals(androidx.compose.ui.graphics.Color(0xff0033aa), custom.basePalette.c0)
        custom.appPalette = preset
        assertFalse(reopen().usingCustom)
        assertEquals(preset.palette, reopen().basePalette)
        assertEquals(0x0033aa, reopen().customRgb)
    }

    @Test
    fun shortcutsMigrateDefaultsAndPreserveExplicitOrderAndEmptyChoices() {
        assertEquals(listOf(PlayerTool.Queue, PlayerTool.Favorite), PlayerTool.restore("v3:Queue,Lyrics,Favorite"))
        assertEquals(PlayerTool.defaults, PlayerTool.restore("v2:Together,Timer,Info,Comments,Favorite,Lyrics,Queue,Volume"))
        assertEquals(listOf(PlayerTool.Queue, PlayerTool.Timer), PlayerTool.restore("v2:Timer,Queue"))
        assertEquals(listOf(PlayerTool.Timer, PlayerTool.Queue), PlayerTool.restore("v3:Timer,Unknown,Queue,Timer"))
        assertEquals(emptyList(), PlayerTool.restore("v3:"))
    }

    @Test
    fun manualThemeMigratesAndSystemChangesOnlyAffectFollowSystem() = withTestPreferences { node ->
        fun reopen(systemDark: Boolean) = PlayerState(darkMode = systemDark, appearanceStore = DesktopAppearanceStore(node))
        assertEquals(ThemeMode.System, reopen(false).themeMode)
        node.putBoolean("dark", true)
        val state = reopen(false)
        assertEquals(ThemeMode.Dark, state.themeMode)
        state.themeMode = ThemeMode.System
        assertFalse(state.dark)
        state.systemDark = true
        assertTrue(state.dark)
        assertFalse(reopen(false).dark)
        state.dark = false
        assertEquals(ThemeMode.Light, reopen(true).themeMode)
        state.systemDark = false
        state.systemDark = true
        assertFalse(state.dark)
    }

    @Test
    fun fmCoverRolesRemainReadableOnLightDarkAndMonochromeSleeves() {
        val palettes = AppPalette.entries.map { it.palette } + listOf(
            AmbientPalette(Color.Gray),
            AmbientPalette(Color.Yellow, Color.Red),
        )
        for (palette in palettes) for (dark in listOf(false, true)) {
            val fm = ambientScheme(palette, dark)
            assertTrue(contrast(fm.onSurface, fm.surfaceContainer) >= 4.5f)
            assertTrue(contrast(fm.tertiary, fm.surfaceContainer) >= 3f)
            assertTrue(contrast(fm.onPrimary, fm.primary) >= 4.5f)
            assertTrue(contrast(fm.onTertiary, fm.tertiary) >= 4.5f)
        }
    }

    @Test
    fun paletteChoicesRemainDistinctAndReadableInBothModes() {
        for (dark in listOf(true, false)) {
            val schemes = AppPalette.entries.map { ambientScheme(it.palette, dark) }
            assertEquals(AppPalette.entries.size, schemes.distinctBy { it.primary }.size)
            for (scheme in schemes) {
                assertTrue(contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5f)
                assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
                assertTrue(contrast(scheme.onSurface, scheme.surfaceContainerHigh) >= 4.5f)
                assertTrue(contrast(scheme.onSecondary, scheme.secondary) >= 4.5f)
                assertTrue(contrast(scheme.onTertiary, scheme.tertiary) >= 4.5f)
                assertTrue(contrast(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 4.5f)
                assertTrue(contrast(scheme.onTertiaryContainer, scheme.tertiaryContainer) >= 4.5f)
                assertTrue(contrast(scheme.inverseOnSurface, scheme.inverseSurface) >= 4.5f)
            }
        }
    }

    @Test
    fun localSearchHistorySurvivesRestartAndCanBeDisabled() {
        withTestPreferences { node ->
            fun reopen() = PlayerState(searchHistoryStore = DesktopSearchHistory(node))
            val s = reopen()
            repeat(15) {
                s.query = "artist $it"
                s.rememberSearch()
            }
            s.query = "  Artist   3  "
            s.rememberSearch()
            s.query = "unfinished typing"
            val history = reopen().searchHistory
            assertEquals(12, history.terms.size)
            assertEquals("Artist 3", history.terms.first())
            assertFalse("artist 3" in history.terms)
            assertFalse("unfinished typing" in history.terms)
            s.setSearchHistoryEnabled(false)
            s.rememberSearch()
            assertFalse(reopen().searchHistory.enabled)
            assertTrue(reopen().searchHistory.terms.isEmpty())
            s.setSearchHistoryEnabled(true)
            s.rememberSearch()
            s.clearSearchHistory()
            assertTrue(reopen().searchHistory.terms.isEmpty())
        }
    }

    @Test
    fun editingOneAppearanceOptionOnlyNotifiesThatKey() = withTestPreferences { node ->
        val store = DesktopAppearanceStore(node)
        val initial = store.read()
        store.save(initial)
        val changes = mutableListOf<String>()
        val drained = java.util.concurrent.CountDownLatch(1)
        node.addPreferenceChangeListener { event ->
            if (event.key == "done") drained.countDown() else changes.add(event.key)
        }
        val next = initial.copy(lyricBlur = !initial.lyricBlur)
        store.save(next)
        node.put("done", "1")
        assertTrue(drained.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(listOf("lyricBlur"), changes)
        assertEquals(next, store.read())
        store.save(next)
        node.putBoolean("lyricBlur", initial.lyricBlur)
        assertEquals(initial, store.read())
        store.save(next)
        assertEquals(next, store.read())
    }

    @Test
    fun lyricOffsetsEvictTheLeastRecentlyEditedSongAcrossRestarts() = withTestPreferences { node ->
        val sample = runBlocking { LocalIeyRepository.dailySongs().first() }
        fun open() = PlayerState(appearanceStore = DesktopAppearanceStore(node))
        fun PlayerState.select(id: Int) {
            val song = sample.copy(id = id.toULong())
            play(song, listOf(song))
        }
        node.put("lyricOffsets", (1..200).joinToString(",") { "$it:200" })
        open().apply {
            select(1)
            lyricOffset = 200
        }
        open().apply {
            select(201)
            lyricOffset = -20000
        }
        open().apply {
            select(1)
            assertEquals(200L, lyricOffset)
            select(2)
            assertEquals(0L, lyricOffset)
            select(201)
            assertEquals(-15000L, lyricOffset)
            lyricOffset = 0
        }
        assertEquals(0L, open().apply { select(201) }.lyricOffset)
    }

    @Test
    fun restoresAllAppearanceChoicesWhenReopening() {
        withTestPreferences { node ->
            val initial = PlayerState(appearanceStore = DesktopAppearanceStore(node))
            assertTrue(initial.dark)
            assertFalse(initial.reduced)
            assertEquals(BackgroundStyle.PlayerStageOnly, initial.style)
            assertEquals(AppPalette.Ocean, initial.appPalette)
            initial.dark = false
            initial.reduced = true
            initial.style = BackgroundStyle.FullAmbientFlow
            assertEquals(PaletteStyle.Cmf, initial.paletteStyle)
            assertFalse(initial.highContrastDark)
            assertTrue(initial.squareArtistPhoto)
            initial.squareArtistPhoto = false
            initial.highContrastDark = true
            initial.paletteStyle = PaletteStyle.Expressive
            initial.appPalette = AppPalette.Iris
            initial.startupTab = Tab.Library
            initial.lyricSize = LyricSize.Large
            initial.lyricAlignment = studio.iey.theme.LyricAlignment.Right
            initial.lyricBlur = false
            initial.showPlayerCredits = false
            initial.showSideLyrics = false
            initial.showPlayerTools = false
            initial.playerTools = listOf(PlayerTool.Timer, PlayerTool.Favorite)
            initial.lyricWordTiming = false
            initial.lyricTranslations = false
            initial.lyricRomanization = true
            initial.systemMedia = false
            initial.autoResume = true
            assertEquals(Tab.Home, initial.tab)
            node.flush()

            val reopened = PlayerState(appearanceStore = DesktopAppearanceStore(Preferences.userRoot().node(node.absolutePath())))
            assertFalse(reopened.dark)
            assertTrue(reopened.reduced)
            assertEquals(BackgroundStyle.FullAmbientFlow, reopened.style)
            assertFalse(reopened.squareArtistPhoto)
            assertTrue(reopened.highContrastDark)
            assertEquals(PaletteStyle.Expressive, reopened.paletteStyle)
            assertEquals(AppPalette.Iris, reopened.appPalette)
            assertEquals(Tab.Library, reopened.tab)
            assertEquals(listOf(Tab.Library.name), reopened.stack.toList())
            assertEquals(LyricSize.Large, reopened.lyricSize)
            assertEquals(studio.iey.theme.LyricAlignment.Right, reopened.lyricAlignment)
            assertFalse(reopened.lyricBlur)
            assertFalse(reopened.showPlayerCredits)
            assertFalse(reopened.showSideLyrics)
            assertFalse(reopened.showPlayerTools)
            assertEquals(listOf(PlayerTool.Timer, PlayerTool.Favorite), reopened.playerTools)
            assertFalse(reopened.lyricWordTiming)
            assertFalse(reopened.lyricTranslations)
            assertTrue(reopened.lyricRomanization)
            assertFalse(reopened.systemMedia)
            assertFalse(reopened.lyrics)
            assertTrue(reopened.autoResume)
        }
    }

    @Test
    fun unknownStyleKeepsOtherPreferencesAndMissingThemeUsesTheSuppliedDefault() {
        withTestPreferences { node ->
            node.put("style", "obsolete")
            node.put("palette", "obsolete")
            node.put("startupTab", "Search")
            node.put("lyricSize", "obsolete")
            node.putBoolean("reducedMotion", true)
            val state = PlayerState(darkMode = false, appearanceStore = DesktopAppearanceStore(node))
            assertFalse(state.dark)
            assertTrue(state.reduced)
            assertEquals(BackgroundStyle.PlayerStageOnly, state.style)
            assertEquals(AppPalette.Ocean, state.appPalette)
            assertEquals(Tab.Home, state.tab)
            assertEquals(LyricSize.Standard, state.lyricSize)
            assertTrue(state.lyricTranslations && state.lyricWordTiming)
        }
    }

    @Test
    fun playbackPreferencesReachTheNextStreamAndSurviveRestart() = withTestPreferences { node ->
        var requested: Quality? = null
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality) =
                LocalIeyRepository.streamInfo(id, quality).also { requested = quality }
        }
        val initial = PlayerState(repository = repo, playbackPreferences = DesktopPlaybackPreferences(node))
        initial.preferQuality(Quality.Hires)
        initial.changePlaybackMode(PlaybackMode.RepeatTrack)
        initial.rememberPlayback(false)
        initial.adjustVolume(.42f)
        initial.saveVolume()
        val reopened = PlayerState(repository = repo, playbackPreferences = DesktopPlaybackPreferences(node))
        assertEquals(.42f, reopened.volume)
        assertEquals(PlaybackMode.RepeatTrack, reopened.playbackMode)
        assertFalse(reopened.rememberPosition)
        runBlocking { reopened.loadStream(LocalIeyRepository.dailySongs().first().id) }
        assertEquals(Quality.Hires, requested)
        reopened.toggleMute()
        val muted = PlayerState(repository = repo, playbackPreferences = DesktopPlaybackPreferences(node))
        assertEquals(0f, muted.volume)
        muted.toggleMute()
        assertEquals(.42f, muted.volume)
    }

    private fun withTestPreferences(test: (Preferences) -> Unit) {
        val node = Preferences.userRoot().node("studio/iey/tests/" + UUID.randomUUID())
        try {
            test(node)
        } finally {
            node.removeNode()
            node.flush()
        }
    }
}

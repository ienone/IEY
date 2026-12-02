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
import studio.iey.theme.LyricSize
import studio.iey.theme.ThemeMode
import studio.iey.theme.AppPalette
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.ambientScheme
import studio.iey.theme.AmbientPalette
import studio.iey.theme.fmPalette

class AppearanceSettingsTest {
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
            AmbientPalette(Color.White, Color.Black, Color.Gray, Color.LightGray),
            AmbientPalette(Color.Yellow, Color.White, Color.Red, Color.DarkGray),
        )
        for (palette in palettes) for (dark in listOf(false, true)) {
            val fm = palette.fmPalette(dark)
            assertTrue(contrast(fm.ink, fm.paper) >= 4.5f)
            assertTrue(contrast(fm.wave, fm.paper) >= 3f)
            assertTrue(contrast(fm.onButton, fm.play) >= 4.5f)
            assertTrue(contrast(fm.onButton, fm.pause) >= 4.5f)
            assertTrue(fm.pause != fm.play)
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
            initial.appPalette = AppPalette.Iris
            initial.startupTab = Tab.Library
            initial.lyricSize = LyricSize.Large
            initial.lyricAlignment = studio.iey.theme.LyricAlignment.Right
            initial.lyricBlur = false
            initial.showPlayerCredits = false
            initial.showSideLyrics = false
            initial.showPlayerTools = false
            initial.playerTools = setOf(studio.iey.theme.PlayerTool.Timer)
            initial.lyricWordTiming = false
            initial.lyricTranslations = false
            initial.lyricRomanization = true
            initial.systemMedia = false
            initial.openWithLyrics = true
            initial.autoResume = true
            assertEquals(Tab.Home, initial.tab)
            node.flush()

            val reopened = PlayerState(appearanceStore = DesktopAppearanceStore(Preferences.userRoot().node(node.absolutePath())))
            assertFalse(reopened.dark)
            assertTrue(reopened.reduced)
            assertEquals(BackgroundStyle.FullAmbientFlow, reopened.style)
            assertEquals(AppPalette.Iris, reopened.appPalette)
            assertEquals(Tab.Library, reopened.tab)
            assertEquals(listOf(Tab.Library.name), reopened.stack.toList())
            assertEquals(LyricSize.Large, reopened.lyricSize)
            assertEquals(studio.iey.theme.LyricAlignment.Right, reopened.lyricAlignment)
            assertFalse(reopened.lyricBlur)
            assertFalse(reopened.showPlayerCredits)
            assertFalse(reopened.showSideLyrics)
            assertFalse(reopened.showPlayerTools)
            assertEquals(setOf(studio.iey.theme.PlayerTool.Timer), reopened.playerTools)
            assertFalse(reopened.lyricWordTiming)
            assertFalse(reopened.lyricTranslations)
            assertTrue(reopened.lyricRomanization)
            assertFalse(reopened.systemMedia)
            assertTrue(reopened.lyrics)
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

package studio.iey

import androidx.compose.ui.graphics.Color
import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.navigation.PlayerState

internal suspend fun PlayerState.loadLibrary() = coroutineScope {
    libraryRequests.values.forEach { load -> launch { load() } }
}

class MusicWorkspaceTest {
    @Test fun gridRowsReadOnlyVisibleItemsAndKeepTheLastPartialRow() {
        var reads = 0
        val catalog = object : AbstractList<Int>() {
            override val size = 10_001
            override fun get(index: Int) = index.also { reads++ }
        }
        val rows = catalog.gridRows(4)
        assertEquals(2501, rows.size)
        assertEquals(listOf(400, 401, 402, 403), rows[100])
        assertEquals(listOf(10_000), rows.last())
        assertEquals(5, reads)
        assertFailsWith<IndexOutOfBoundsException> { rows[rows.size] }
        assertFailsWith<IllegalArgumentException> { catalog.gridRows(0) }
        assertTrue(emptyList<Int>().gridRows(2).isEmpty())
        assertEquals(listOf(listOf(1, 2)), listOf(1, 2).gridRows(2))
    }

    @Test fun listeningExcludesPausesSeeksAndOtherAccounts() {
        val heard = studio.iey.navigation.HeardTime()
        heard.sample(1, 1u, 0, true)
        heard.sample(1, 1u, 1000, false)
        heard.sample(1, 1u, 30000, true)
        heard.discontinuity()
        heard.sample(1, 1u, 31000, true)
        heard.sample(1, 1u, 32000, true)
        assertEquals(2u, heard.finish(1, 1u))
        assertEquals(0u, heard.finish(1, 1u))
        heard.sample(1, 1u, 0, true)
        heard.sample(1, 1u, 1000, true)
        assertEquals(0u, heard.finish(1, 2u))
    }

    @Test fun sharedLinksAcceptDesktopMobileAndPastedDescriptions() {
        assertEquals("list/42", sharedMusic("分享歌单 https://music.163.com/#/playlist?id=42&userid=1")?.route)
        assertEquals("shared-song/35", sharedMusic("https://y.music.163.com/m/song?app=1&id=35")?.route)
        assertEquals("artist/8", sharedMusic("https://music.163.com/artist/8")?.route)
        assertEquals("album/11", sharedMusic("https://music.163.com/album?id=11")?.route)
        assertNull(sharedMusic("https://music.163.com.example.org/song?id=1"))
        assertNull(sharedMusic("https://music.163.com/song?userid=10"))
        assertNull(sharedMusic("https://music.163.com/song?id=0"))
    }

    @Test fun sortingAndFilteringPreserveOriginalOrder() {
        val a = TrackSummary(1u, "Night", listOf("A", "Guest"), "星", 42000)
        val b = TrackSummary(2u, "Day", listOf("B"), "月", 22000)
        val tracks = listOf(a, b)
        assertEquals(listOf(a), playlistView(tracks, " guest ", TrackOrder.Title))
        assertEquals(listOf(b), playlistView(tracks, "月", TrackOrder.Artist))
        assertEquals(listOf(b, a), playlistView(tracks, "", TrackOrder.Duration))
        assertEquals(listOf(a, b), tracks)
    }

    @Test fun clearingKeepsPlaybackAndDoesNotResurrectShuffledTracks() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val s = PlayerState()
        s.play(songs[1], songs, "playlist/42")
        s.changePlaybackMode(PlaybackMode.Shuffle)
        s.syncPlayback(1200, true)
        s.clearUpcoming()
        s.changePlaybackMode(PlaybackMode.ListLoop)
        assertEquals(listOf(songs[1]), s.upcoming)
        assertEquals(1200L, s.positionMs)
        assertTrue(s.playing)
        assertNull(s.queueSource)
        s.changePlaybackMode(PlaybackMode.InOrder)
        s.play(songs[1], songs, "daily")
        s.clearUpcoming()
        assertEquals(songs.take(2), s.upcoming)
        assertTrue(s.nextInQueue.isEmpty())
    }
}

class DeviceMusicTest {
    @Test fun firstAccessRetriesAndSharesOneIndexAcrossPlaybackAndImports() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("iey-lazy-index").toFile()
        try {
            val index = dir.resolve("library.json")
            check(index.mkdir())
            val source = deviceMusicSource(dir)
            val player = PlayerState(deviceMusic = source)
            assertNull(source.library)
            assertFailsWith<java.io.IOException> { source.open() }
            assertNull(source.library)
            check(index.delete())
            val song = dir.resolve("track.flac")
            song.resolveSibling("track.lrc").writeText("[00:01]Hello")
            val opened = List(8) { async { source.open() } }.awaitAll()
            opened.forEach { assertSame(source.library, it) }
            player.importMusic({ listOf(song.path) }) { DeviceTags("Track", "", "", 6000) }
            val track = opened.first().songs.single()
            val restored = PlayerState(deviceMusic = deviceMusicSource(dir))
            restored.play(track, listOf(track), "device")
            restored.loadLyrics(track.id)
            assertEquals("Hello", restored.verses?.lines?.single()?.text)
            assertEquals(song.path, restored.deviceMusic?.library?.location(track.id))
        } finally { dir.deleteRecursively() }
    }

    @Test fun indexSurvivesRestartAndReadsAdjacentTimedLyrics() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("iey-device-test").toFile()
        try {
            val file = dir.resolve("夜曲.flac")
            file.resolveSibling("夜曲.lrc").writeText("[00:01.20][00:03.100]第一句\n[00:02]第二句\n[999999999999999999999:00]坏时间\n[999999999999999:00]溢出")
            val library = FileMusicLibrary(dir)
            assertEquals(1, library.add(listOf(file.path, file.path)) { DeviceTags("夜曲", "歌手", "专辑", 6000) })
            val reopened = FileMusicLibrary(dir)
            val song = reopened.songs.single()
            assertTrue(song.id.isDeviceSong)
            assertEquals(file.path, reopened.location(song.id))
            assertEquals(listOf(1200L, 2000L, 3100L), reopened.lyrics(song.id).lines.map { it.startMs })
            assertNull(reopened.location(1u))
            file.writeText("original")
            reopened.remove(song.id)
            assertTrue(FileMusicLibrary(dir).songs.isEmpty())
            assertEquals("original", file.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun equalizerRejectsOutOfRangeStoredValues() {
        val flat = studio.iey.navigation.EqualizerSettings()
        assertEquals(flat, studio.iey.navigation.EqualizerSettings.decode("0,99,0,0,0,120"))
        val preset = flat.copy(bands = listOf(-2, 0, 3, 2, 0), balance = -10)
        assertEquals(preset, studio.iey.navigation.EqualizerSettings.decode(preset.encode()))
    }
}

class MusicPresentationTest {
    @Test fun excerptsPreserveOrderAndKeepDeviceIdsPrivate() {
        val song = TrackSummary(DeviceIdBase, "Song", listOf("Artist"), "", 6000)
        val lines = listOf(LyricCue(0, LyricLine(0, null, "A", emptyList(), "甲")),
            LyricCue(1, LyricLine(1, null, "B", emptyList(), null)))
        assertEquals("A\n甲\nB\n\n《Song》 Artist", excerptText(song, lines, setOf(1, 0), true))
        assertTrue(excerptText(song.copy(id = 42u), lines, setOf(1), false).endsWith("/song?id=42"))
    }

    @Test fun capacityUsesBinaryUnits() {
        assertEquals("0 B", storageLabel(0u))
        assertEquals("1.5 GiB", storageLabel(1610612736u))
        assertFalse(ULong.MAX_VALUE.isDeviceSong)
        assertFalse((DeviceIdBase shl 1).isDeviceSong)
    }

    @Test fun damagedIndexIsPreservedAndCanBeRebuilt() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("iey-index-test").toFile()
        try {
            dir.resolve("library.json").writeText("[")
            val library = FileMusicLibrary(dir)
            assertTrue(library.songs.isEmpty())
            assertEquals("[", dir.listFiles()!!.single { it.extension == "broken" }.readText())
            assertEquals(1, library.add(listOf("song")) { DeviceTags("Song", "", "", 1000) })
            assertEquals("Song", FileMusicLibrary(dir).songs.single().name)
        } finally { dir.deleteRecursively() }
    }

    @Test fun cmfKeepsTextReadableAcrossLightAndDarkSurfaces() {
        for (dark in listOf(false, true)) {
            for (seed in listOf(Color.White, Color.Black, Color.Red, Color.Yellow, Color.Blue)) {
                val scheme = studio.iey.theme.ambientScheme(studio.iey.theme.AmbientPalette(seed), dark)
                for ((bg, fg) in listOf(scheme.primary to scheme.onPrimary, scheme.surface to scheme.onSurface,
                    scheme.tertiaryContainer to scheme.onTertiaryContainer)) {
                    assertTrue(contrast(fg, bg) >= 4.5, "$dark $seed")
                }
            }
        }
    }
}

class DiscoveryControlsTest {
    @Test fun radioSwitchingDoesNotInterruptOrdinaryPlaybackAndFeedbackIsScoped() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        var feedback: Pair<ULong, ULong>? = null
        val api = object : IeyRepository by LocalIeyRepository, MoreDiscovery {
            override suspend fun listener() = Listener(9u, "Listener", null)
            override suspend fun lyricSearch(query: String, offset: Int, limit: Int) = songs
            override suspend fun radioMode(owner: ULong, mode: RadioMode) =
                if (mode == RadioMode.FOCUS) listOf(songs.last()) else emptyList()
            override suspend fun dislikeDaily(owner: ULong, song: ULong) { feedback = owner to song }
        }
        val s = PlayerState(repository = api)
        s.loadLibrary()
        s.loadDaily()
        s.play(songs.first(), songs, "lyric-search/A/B")
        s.chooseRadio(RadioMode.FOCUS)
        assertEquals(songs.first(), s.track)
        assertEquals(songs.last(), s.fmTrack)
        s.chooseRadio(RadioMode.EXPLORE)
        assertEquals(RadioMode.FOCUS, s.radioMode)
        s.returnToOrigin(checkNotNull(s.playbackOrigin()).second, songs.first().id)
        assertEquals("A/B", s.query)
        assertEquals(5, s.facet)
        s.dislikeDaily(songs.first())
        assertEquals(9uL to songs.first().id, feedback)
        assertFalse(songs.first() in s.daily)
        assertEquals(songs.first(), s.track)
        s.toggleFm()
        assertEquals(songs.last(), s.track)
    }
}

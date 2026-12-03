package studio.iey

import java.nio.file.Files
import kotlinx.coroutines.*
import okio.Path.Companion.toOkioPath
import studio.iey.data.*
import studio.iey.navigation.AudioController
import studio.iey.navigation.PlayerState
import kotlin.test.*

class PlaybackSessionTest {
    @Test
    fun repeatedSongsAdvancePastTheSecondOccurrenceAfterEditsAndRestart() = runBlocking {
        val (a, b, c, extra) = LocalIeyRepository.dailySongs()
        val songs = listOf(a, b, a, c)
        val dir = Files.createTempDirectory("iey-repeat-").toFile()
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            files.save("local", PlaybackSession(SavedQueue(songs), Playhead(a.id, 0)))
            val player = PlayerState(sessionStore = files)
            val session = launch { player.observePlaybackSession() }
            try {
                withTimeout(5000) { while (player.track == null) delay(5) }
                player.skip(1)
                player.finishTrack()
                assertEquals(c, player.nextInQueue.first())
                player.removeQueuedSong(1)
                assertEquals(c, player.nextInQueue.first())
                assertNotNull(player.notice?.undo).invoke()
                player.queueSong(extra, playNext = false)
                assertEquals(c, player.nextInQueue.first())
                player.savePlaybackOnExit()
            } finally { session.cancelAndJoin() }

            val restored = PlayerState(sessionStore = FilePlaybackSessions(dir.toOkioPath()))
            val resume = launch { restored.observePlaybackSession() }
            try {
                withTimeout(5000) { while (restored.track == null) delay(5) }
                restored.finishTrack()
                assertEquals(c, restored.track)
                restored.skip(-1)
                assertEquals(c, restored.nextInQueue.first())
                restored.changePlaybackMode(PlaybackMode.Shuffle)
                assertEquals(2, restored.upcoming.count { it.id == a.id })
            } finally { resume.cancelAndJoin() }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun unfinishedPlaylistRestoresItsOrderAndCompletedQueueStopsFetching() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(8)
        val ids = songs.map { it.id }
        val dir = Files.createTempDirectory("iey-playlist-resume-").toFile()
        var reads = 0
        val repo = object : IeyRepository by LocalIeyRepository, PlaylistSongReader {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail =
                fail("The upstream playlist may have changed")
            override suspend fun playlistSongs(ids: List<ULong>): List<TrackSummary> {
                reads++
                assertEquals(songs.drop(3).map { it.id }, ids)
                return songs.drop(3)
            }
        }
        try {
            val store = FilePlaybackSessions(dir.toOkioPath())
            val player = PlayerState(repository = repo, sessionStore = store)
            val session = launch(start = CoroutineStart.UNDISPATCHED) { player.observePlaybackSession() }
            try {
                val page = PlaylistDetail(PlaylistSummary(71u, "分页", 8), null, 8, 0, songs.take(3), trackIds = ids)
                player.cachePlaylist(page, player.previewRevision)
                player.play(songs.first(), page.tracks, "playlist/71")
                player.removeQueuedSong(0)
                withTimeout(5000) { while (store.read("local") == null) delay(5) }
                player.savePlaybackOnExit()
            } finally { session.cancelAndJoin() }
            val restored = PlayerState(repository = repo, sessionStore = store)
            val resume = launch { restored.observePlaybackSession() }
            try {
                withTimeout(5000) { while (restored.track == null) delay(5) }
                restored.completePreviewQueue(71u)
                restored.completePreviewQueue(71u)
                assertEquals(songs - songs[1], restored.upcoming)
                assertEquals(1, reads)
                restored.savePlaybackOnExit()
                assertEquals(emptyList(), store.read("local")?.queue?.playlistOrder)
            } finally { resume.cancelAndJoin() }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun fileKeepsQueueAndPlayheadConsistentAcrossOwnersAndInterruptedUpdates() = runBlocking {
        val dir = Files.createTempDirectory("iey-playback-").toFile()
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            val songs = LocalIeyRepository.dailySongs().take(5)
            val queue = SavedQueue(songs, source = "daily")
            val first = PlaybackSession(queue, Playhead(songs[1].id, 12_345))
            val later = first.copy(head = Playhead(songs[2].id, 31_555))
            files.save("1", first)
            val bytes = dir.resolve("1.queue").readBytes()
            files.save("1", later)
            assertContentEquals(bytes, dir.resolve("1.queue").readBytes())
            assertEquals(later, FilePlaybackSessions(dir.toOkioPath()).read("1"))
            assertNull(files.read("guest"))
            val changed = PlaybackSession(SavedQueue(songs.reversed()), Playhead(songs.last().id, 99))
            files.save("1", changed)
            assertEquals(changed, files.read("1"), "替换曲序后应忽略上一版队列的游标")
            files.save("guest", first)
            dir.resolve("1.position").writeText("{")
            assertEquals(changed, files.read("1"))
            dir.resolve("1.queue").writeText("{")
            assertNull(files.read("1"))
            // A failed restore must invalidate the last successful write. The same
            // queue and cursor can be selected again without either value changing.
            files.save("1", changed)
            assertEquals(changed, FilePlaybackSessions(dir.toOkioPath()).read("1"))
            files.clear("1")
            assertEquals(first, files.read("guest"))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun restoredQueueStaysSilentAndStartsAtExactSavedTime() = runBlocking {
        val dir = Files.createTempDirectory("iey-transport-").toFile()
        try {
            val songs = LocalIeyRepository.dailySongs().take(8)
            val ordered = songs.reversed()
            val original = SavedQueue(ordered, songs.map { it.id }, "album/98")
            val head = Playhead(songs[6].id, 26_137)
            val files = FilePlaybackSessions(dir.toOkioPath())
            files.save("local", PlaybackSession(original, head))
            val calls = mutableListOf<String>()
            val audio = object : AudioController {
                override fun play(id: ULong) { calls += "play $id" }
                override fun toggle(id: ULong) { calls += "toggle $id" }
                override fun pause() { calls += "pause" }
                override fun stop() { calls += "stop" }
                override fun seek(id: ULong, positionMs: Long) { calls += "seek $id $positionMs" }
                override fun setVolume(volume: Float) {}
                override suspend fun synchronize(player: PlayerState) {}
            }
            val player = PlayerState(audio = audio, sessionStore = files)
            player.changePlaybackMode(PlaybackMode.Shuffle)
            val session = launch { player.observePlaybackSession() }
            try {
                withTimeout(5000) { while (player.track?.id != head.songId) delay(5) }
                player.loadDaily()
                assertEquals(ordered, player.upcoming)
                assertEquals(head.positionMs, player.positionMs)
                assertFalse(player.playing)
                assertTrue(calls.isEmpty())
                player.togglePlayback()
                assertEquals(listOf("play ${head.songId}", "seek ${head.songId} 26137"), calls)
                player.changePlaybackMode(PlaybackMode.ListLoop)
                assertEquals(songs, player.upcoming)
                player.syncPlayback(51_337, false)
                player.savePlaybackOnExit()
                assertEquals(51_337L, files.read("local")?.head?.positionMs)
            } finally { session.cancelAndJoin() }
            player.rememberPlayback(false)
            player.observePlaybackSession()
            assertNull(files.read("local"))
        } finally { dir.deleteRecursively() }
    }
}

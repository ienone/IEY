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

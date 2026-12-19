package studio.iey

import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import studio.iey.data.*
import studio.iey.navigation.*

class CoreMigrationTest {
    @Test
    fun fullPreviewKeepsTheCurrentProfileEvenIfTheRosterIsStale() {
        val me = Listener(1u, "我", null)
        val guest = Correspondent(2u, "新昵称", "new.jpg")
        val room = MultiRoom("r", null, listOf(guest), 2, null, 0L, null, true)
        val roster = listOf(guest.copy(name = "旧昵称", avatar = null), Correspondent(3u, "其他成员"))
        assertEquals(guest, room.participants(me, roster).first())
        assertEquals(roster.first(), room.copy(count = 3).participants(me, roster).first())
    }

    @Test
    fun restoreKeepsTheExactDuplicateAndItsSourceOrder() {
        val song = TrackSummary(7u, "A", emptyList(), "", 12_000)
        val queue = SavedQueue(listOf(song, song.copy(id = 9u), song), originalIds = listOf(7u, 7u, 9u))
        val playback = PlaybackSession(queue, Playhead(7u, 21_000, 2))
        val plan = assertNotNull(restoreQueue(playback))
        assertEquals(2, plan.slot)
        assertEquals(listOf(0, 2, 1), plan.originals)
        assertEquals(12_000L, plan.position)
        assertTrue(plan.ended)
        assertNull(restoreQueue(playback.copy(head = Playhead(42u, 0))))
    }

    @Test
    fun skipObeysModeAtBothEdges() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(3)
        val player = PlayerState()
        player.play(songs.first(), songs)
        player.changePlaybackMode(PlaybackMode.ListLoop)
        player.skip(-1)
        assertEquals(songs.last().id, player.track?.id)
        player.changePlaybackMode(PlaybackMode.InOrder)
        player.skip(1)
        assertEquals(songs.last().id, player.track?.id)
        player.changePlaybackMode(PlaybackMode.ListLoop)
        player.skip(1)
        assertEquals(songs.first().id, player.track?.id)
    }

    @Test
    fun decoderRequestsPreserveSelectionUntilReplay() {
        val start = nextRequest(null, AudioCommand.PLAY, 42u, 23L, false)
        val pause = nextRequest(start, AudioCommand.PAUSE, 42u, null, false)
        assertSame(start.selection, pause.selection)
        assertFalse(pause.play)
        assertEquals(23L, pause.seekMs)
        val seek = nextRequest(pause, AudioCommand.SEEK, 42u, 1_000L, false)
        assertEquals(1L, seek.seekVersion)
        assertFalse(seek.play)
        val replay = nextRequest(seek, AudioCommand.PLAY, 42u, null, false)
        assertNotSame(seek.selection, replay.selection)
        assertTrue(replay.play)
        assertNull(replay.seekMs)
    }

    @Test
    fun readsExistingJvmLibraryAndRoundTripsThroughRust() = runBlocking {
        val dir = Files.createTempDirectory("iey-core-index").toFile()
        try {
            val index = dir.resolve("library.json")
            index.writeText("""[{"location":"song-0","song":{"id":8462414634449410534,"name":"A",
                "artists":[],"album":"","durationMs":5000}}]""")
            val library = FileMusicLibrary(dir)
            val id = library.songs.single().id
            assertTrue(id.isDeviceSong)
            val location = dir.resolve("local.mp3").absolutePath
            dir.resolve("local.lrc").writeText("[offset:100]\n[00:01.3][00:05:12]A")
            val count = library.add(listOf("song-0", location, location)) { DeviceTags("B", "甲", "", 5200) }
            assertEquals(2, count)
            val restored = FileMusicLibrary(dir)
            assertEquals(id, restored.songs.first().id)
            val local = restored.songs.last()
            assertEquals(location, restored.location(local.id))
            assertEquals(listOf(1200L, 5020L), restored.lyrics(local.id).lines.map { it.startMs })
            restored.remove(local.id)
            assertEquals("B", FileMusicLibrary(dir).songs.single().name)
        } finally {
            dir.deleteRecursively()
        }
    }
}

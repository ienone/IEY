package studio.iey

import java.nio.file.Files
import okio.Path.Companion.toOkioPath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import studio.iey.data.*
import studio.iey.navigation.*

class CoreMigrationTest {
    @Test
    fun pageIdsAreDistinctWithinAndAcrossBatches() {
        val rows = DistinctRows<ULong> { it }
        assertTrue(rows.append(listOf(2uL, 2uL, 7uL)))
        val first = rows.items
        assertTrue(rows.append(listOf(7uL, 9uL)))
        assertFalse(rows.append(listOf(7uL, 9uL)))
        assertEquals(listOf(2uL, 7uL), first)
        assertEquals(listOf(2uL, 7uL, 9uL), rows.items)
    }

    @Test
    fun searchTermsNormalizeWhitespaceAndPromoteWithoutDuplicates() {
        val terms = SearchHistory.restore(true, "Artist\n B \t C \n" + "🎤".repeat(81))
        assertEquals(listOf("artist", "B C"), terms.adding(" artist  ").terms)
        assertEquals(12, (1..15).fold(terms) { history, n -> history.adding("$n") }.terms.size)
    }

    @Test
    fun checkpointsAndHistoryWorkInBothDirections() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("iey-session")
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            val song = TrackSummary(8u, "一", listOf("甲"), "专辑", 9000, artistRefs = listOf(ArtistRef(4u, "甲")))
            val queue = SavedQueue(listOf(song, song.copy(id = 12u), song), originalSlots = listOf(2, 0, 1),
                source = "playlist/9", fetched = 3, manualIds = setOf(12uL), sourcePositions = listOf(0, 1, -1))
            val initial = Playhead(8u, 23, 2)
            val queuePath = dir.resolve("5.queue")
            Files.writeString(queuePath, """{"revision":"old","queue":""" + Json.encodeToString(queue) +
                ""","initial":""" + Json.encodeToString(initial) + "}")
            val session = PlaybackSession(queue, initial)
            assertEquals(session, files.read("5"))
            val original = Files.readString(queuePath)
            val moved = session.copy(head = initial.copy(positionMs = 3000))
            files.save("5", moved)
            assertEquals(original, Files.readString(queuePath))
            assertEquals(moved, FilePlaybackSessions(dir.toOkioPath()).read("5"))
            val changed = moved.copy(queue = queue.copy(source = "daily"), head = initial.copy(positionMs = 7000))
            files.save("5", changed)
            assertEquals(changed, files.read("5"))
            val raw = Json.parseToJsonElement(Files.readString(queuePath)).jsonObject.getValue("queue")
            assertEquals(changed.queue, Json.decodeFromString<SavedQueue>(raw.toString()))
            val history = LocalPlayHistory(plays = listOf(RecentPlay(song, 210, 50, 3, 40)),
                older = mapOf(44uL to SongStats(22, 1, 7)))
            Files.writeString(dir.resolve("5.history"), Json.encodeToString(history))
            assertEquals(history, files.readHistory("5"))
            files.saveHistory("5", history)
            assertEquals(history, Json.decodeFromString<LocalPlayHistory>(Files.readString(dir.resolve("5.history"))))
            files.saveReceipts(5u, mapOf("read/1" to 678L))
            assertEquals(678L, files.readReceipts(5u)["read/1"])
            assertNull(files.read("6"))
            files.clear("5")
            assertNull(files.read("5"))
            assertEquals(history, files.readHistory("5"))
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test
    fun androidPlayerResumesTheDuplicateAndSavesTheNewSelectionOnExit() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("iey-shared")
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            val song = TrackSummary(4u, "A", emptyList(), "", 5000)
            val saved = PlaybackSession(SavedQueue(listOf(song, song.copy(id = 8u), song)), Playhead(4u, 500, 2))
            files.save("guest", saved)
            val restored = CompletableDeferred<Playhead>()
            val store = object : PlaybackSessionStore by files {
                override suspend fun save(owner: String, value: PlaybackSession) {
                    files.save(owner, value)
                    restored.complete(value.head)
                }
            }
            val player = PlayerState(repository = LocalIeyRepository, sessionStore = store)
            val observer = launch { player.observePlaybackSession() }
            try {
                assertEquals(saved.head, withTimeout(5_000) { restored.await() })
                assertFalse(player.playing)
                assertEquals(500L, player.positionMs)
            } finally {
                observer.cancelAndJoin()
            }
            player.skip(1)
            player.seekMs(850)
            player.savePlaybackOnExit()
            assertEquals(Playhead(4u, 850, 0), files.read("guest")?.head)
        } finally { dir.toFile().deleteRecursively() }
    }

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
        val player = PlayerState(repository = LocalIeyRepository)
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
        val commands = createTransport()
        val start = commands.send(null, AudioCommand.PLAY, 42u, 23L, false)
        val pause = commands.send(start, AudioCommand.PAUSE, 42u, null, false)
        assertSame(start.selection, pause.selection)
        assertFalse(pause.play)
        assertEquals(23L, pause.seekMs)
        val seek = commands.send(pause, AudioCommand.SEEK, 42u, 1_000L, false)
        assertEquals(1L, seek.seekVersion)
        assertFalse(seek.play)
        val replay = commands.send(seek, AudioCommand.PLAY, 42u, null, false)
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

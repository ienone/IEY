package studio.iey

import java.nio.file.Files
import kotlinx.coroutines.*
import okio.Path.Companion.toOkioPath
import studio.iey.data.*
import studio.iey.navigation.AudioController
import studio.iey.navigation.PlayerState
import studio.iey.navigation.QueueRow
import studio.iey.navigation.restoreOrder
import kotlin.test.*

class PlaybackSessionTest {
    @Test
    fun movingAcrossBlocksAndTheQueueEndPreservesPublishedOrders() = runBlocking {
        val seed = LocalIeyRepository.dailySongs().first()
        val random = kotlin.random.Random(72)
        for (size in listOf(3, 127, 128, 129, 513)) {
            val songs = List(size) { seed.copy(id = it.toULong() + 1u) }
            val player = PlayerState()
            player.play(songs[size / 2], songs)
            val expected = player.nextInQueue.toMutableList()
            repeat(80) { step ->
                if (step % 7 == 0) {
                    expected.add(checkNotNull(player.track))
                    player.skip(1)
                    assertEquals(expected.removeAt(0), player.track)
                }
                val snapshot = player.nextInQueue
                val before = expected.toList()
                val from = random.nextInt(expected.size)
                val to = random.nextInt(expected.size)
                expected.add(to, expected.removeAt(from))
                player.moveQueuedSong(from, to)
                assertEquals(before, snapshot)
                assertEquals(expected, player.nextInQueue)
            }
        }
    }

    @Test
    fun shuffledMovesRestoreTheSameSideOfTheTarget() = runBlocking {
        val seed = LocalIeyRepository.dailySongs().first()
        val songs = List(261) { seed.copy(id = it.toULong() + 1u) }
        val player = PlayerState()
        player.startShuffled(songs, "album/7")
        val original = songs.toMutableList()
        val random = kotlin.random.Random(73)
        repeat(80) {
            val next = player.nextInQueue
            val from = random.nextInt(next.size)
            val to = random.nextInt(next.size)
            if (from != to) {
                val moved = next[from]
                original.remove(moved)
                original.add(original.indexOf(next[to]) + if (from < to) 1 else 0, moved)
                player.moveQueuedSong(from, to)
            }
        }
        player.changePlaybackMode(PlaybackMode.ListLoop)
        assertEquals(original, player.upcoming)
    }

    @Test
    fun selectingFromSameLibraryReusesRowsButDetectsReordersAndMetadataChanges() = runBlocking {
        val (a, b, c) = LocalIeyRepository.dailySongs()
        val library = mutableListOf(a, b, c)
        val player = PlayerState()
        player.play(a, library, "device")
        val snapshot = player.upcoming
        player.play(b, library, "device")
        assertSame(snapshot, player.upcoming)
        assertEquals(c, player.nextInQueue.first())

        library.reverse()
        player.play(b, library, "device")
        assertEquals(a, player.nextInQueue.first())
        library[0] = c.copy(name = "Updated")
        player.play(a, library, "device")
        assertEquals("Updated", player.nextInQueue.first().name)
        assertEquals(listOf(a, b, c), snapshot)
    }

    @Test
    fun quittingDuringRestoreOnlySavesAnExplicitSelection() = runBlocking {
        var written: PlaybackSession? = null
        val store = object : PlaybackSessionStore {
            override suspend fun read(owner: String): PlaybackSession? = awaitCancellation()
            override suspend fun save(owner: String, value: PlaybackSession) { written = value }
            override suspend fun clear(owner: String) = Unit
        }
        val player = PlayerState(sessionStore = store)
        val loading = launch(start = CoroutineStart.UNDISPATCHED) { player.observePlaybackSession() }
        try {
            player.loadDaily()
            player.savePlaybackOnExit()
            assertNull(written)
            val songs = LocalIeyRepository.dailySongs()
            player.selectSong(1, songs, "daily")
            player.savePlaybackOnExit()
            assertEquals(songs[1].id, written?.head?.songId)
        } finally { loading.cancelAndJoin() }
    }

    @Test
    fun pagedCopiesKeepTheirSourcePositionsAcrossShuffleRemovalAndRestart() = runBlocking {
        val (a, b, c) = LocalIeyRepository.dailySongs()
        val songs = listOf(a, b, a, c)
        val source = "playlist/71"
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int) =
                PlaylistDetail(PlaylistSummary(id, "分页", 4), null, 4, offset, songs.drop(offset))
        }
        val dir = Files.createTempDirectory("iey-source-rows-").toFile()
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            val player = PlayerState(repository = repo, sessionStore = files)
            val observing = launch(start = CoroutineStart.UNDISPATCHED) { player.observePlaybackSession() }
            try {
                player.selectSong(0, songs.take(2), source)
                withTimeout(5000) { while (files.read("local") == null) delay(5) }
                player.changePlaybackMode(PlaybackMode.Shuffle)
                player.completePreviewQueue(71u)
                val snapshot = player.upcoming
                player.selectSong(2, songs, source)
                assertSame(snapshot, player.upcoming)
                assertTrue(player.isCurrentRow(2, songs, source))
                assertFalse(player.isCurrentRow(0, songs, source))
                assertFalse(player.isCurrentRow(0, songs.take(2), source))
                player.removeQueuedSong(player.nextInQueue.indexOf(a))
                player.savePlaybackOnExit()
            } finally { observing.cancelAndJoin() }

            val restored = PlayerState(sessionStore = FilePlaybackSessions(dir.toOkioPath()))
            val resume = launch { restored.observePlaybackSession() }
            try {
                withTimeout(5000) { while (restored.track == null) delay(5) }
                assertTrue(restored.isCurrentRow(2, songs, source))
                assertFalse(restored.isCurrentRow(0, songs, source))
                assertEquals(c, restored.nextInQueue.first())
                restored.selectSong(0, songs, source)
                assertEquals(b, restored.nextInQueue.first())
                assertEquals(songs, restored.upcoming)
            } finally { resume.cancelAndJoin() }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun legacyShuffleConsumesEachCopyOnceAndRejectsBrokenPermutations() = runBlocking {
        val (a, b) = LocalIeyRepository.dailySongs()
        val songs = listOf(a, a, b)
        val rows = songs.mapIndexed { index, song -> QueueRow(index.toLong(), song) }
        val legacy = SavedQueue(songs, listOf(a.id, b.id, a.id))
        assertEquals(listOf(rows[0], rows[2], rows[1]), legacy.restoreOrder(rows))
        assertNull(legacy.copy(originalIds = listOf(a.id, b.id, b.id)).restoreOrder(rows))
        for (slots in listOf(listOf(0, 1), listOf(1, 1, 2), listOf(-1, 0, 1), listOf(0, 1, 3)))
            assertNull(legacy.copy(originalSlots = slots).restoreOrder(rows))
    }

    @Test
    fun queueDragSavesOnceOnReleaseAndExitStillCapturesAnUnfinishedMove() = runBlocking {
        val writes = mutableListOf<PlaybackSession>()
        val store = object : PlaybackSessionStore {
            override suspend fun read(owner: String): PlaybackSession? = null
            override suspend fun save(owner: String, value: PlaybackSession) { writes.add(value) }
            override suspend fun clear(owner: String) = Unit
        }
        val player = PlayerState(sessionStore = store)
        val songs = LocalIeyRepository.dailySongs().take(6)
        player.play(songs.first(), songs)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { player.observePlaybackSession() }
        suspend fun frame() {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            yield()
        }
        try {
            assertEquals(1, writes.size)
            player.draggingQueue = true
            repeat(100) {
                player.moveQueuedSong(0, 1)
                frame()
            }
            player.moveQueuedSong(0, 2)
            frame()
            assertEquals(1, writes.size)
            player.draggingQueue = false
            frame()
            assertEquals(2, writes.size)
            assertEquals(player.upcoming, writes.last().queue.tracks)
            player.draggingQueue = true
            player.moveQueuedSong(2, 0)
            player.savePlaybackOnExit()
            assertEquals(songs, writes.last().queue.tracks)
            assertNotEquals(songs, writes[1].queue.tracks)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun shuffleAndRestartKeepTheSelectedOccurrence() = runBlocking {
        val (a, b, c) = LocalIeyRepository.dailySongs()
        val songs = listOf(a, b, a, c)
        val dir = Files.createTempDirectory("iey-shuffled-repeat-").toFile()
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            val player = PlayerState(sessionStore = files)
            val observing = launch(start = CoroutineStart.UNDISPATCHED) { player.observePlaybackSession() }
            try {
                player.play(a, songs)
                player.skip(2)
                player.changePlaybackMode(PlaybackMode.Shuffle)
                player.changePlaybackMode(PlaybackMode.InOrder)
                assertEquals(listOf(c), player.nextInQueue)
                player.changePlaybackMode(PlaybackMode.Shuffle)
                withTimeout(5000) { while (files.read("local") == null) delay(5) }
                player.savePlaybackOnExit()
            } finally { observing.cancelAndJoin() }
            val restored = PlayerState(sessionStore = files)
            restored.changePlaybackMode(PlaybackMode.Shuffle)
            val resume = launch { restored.observePlaybackSession() }
            try {
                withTimeout(5000) { while (restored.track == null) delay(5) }
                assertEquals(player.upcoming, restored.upcoming)
                restored.changePlaybackMode(PlaybackMode.InOrder)
                assertEquals(songs, restored.upcoming)
                assertEquals(listOf(c), restored.nextInQueue)
            } finally { resume.cancelAndJoin() }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun removingTheOtherCopyInShuffleKeepsTheCurrentCopyInItsOriginalPlace() = runBlocking {
        val (a, b, c) = LocalIeyRepository.dailySongs()
        val player = PlayerState()
        player.play(a, listOf(a, b, a, c))
        player.changePlaybackMode(PlaybackMode.Shuffle)
        player.removeQueuedSong(player.nextInQueue.indexOf(a))
        player.changePlaybackMode(PlaybackMode.InOrder)
        assertEquals(listOf(a, b, c), player.upcoming)
        assertEquals(listOf(b, c), player.nextInQueue)
    }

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

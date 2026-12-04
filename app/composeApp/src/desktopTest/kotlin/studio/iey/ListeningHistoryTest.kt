package studio.iey

import java.nio.file.Files
import kotlinx.coroutines.*
import okio.Path.Companion.toOkioPath
import studio.iey.data.*
import kotlin.test.*

class ListeningHistoryTest {
    @Test
    fun restoresEarlyPlaysOnceAndKeepsDisabledHistoryAcrossRestarts() = runBlocking {
        val dir = Files.createTempDirectory("iey-local-history-").toFile()
        try {
            val files = FilePlaybackSessions(dir.toOkioPath())
            val songs = LocalIeyRepository.dailySongs().take(4)
            val original = LocalPlayHistory(plays = listOf(RecentPlay(songs[0], 1)))
            files.saveHistory("101", original)
            val wait = CompletableDeferred<Unit>()
            val delayed = object : PlaybackHistoryStore by files {
                override suspend fun readHistory(owner: String): LocalPlayHistory {
                    wait.await()
                    return files.readHistory(owner)
                }
            }
            val first = ListeningHistory(delayed)
            val observing = launch(start = CoroutineStart.UNDISPATCHED) { first.observe("101") { fail(it) } }
            first.record(songs[1], 8)
            first.record(songs[0], 12)
            wait.complete(Unit)
            withTimeout(5000) { while (!first.ready) delay(5) }
            assertEquals(listOf(songs[0], songs[1]), first.value.plays.map { it.track })
            first.enable(false)
            first.record(songs[2], 20)
            observing.cancelAndJoin()
            // Clearing the saved playback position is independent from deleting listening history.
            files.clear("101")
            val restored = ListeningHistory(FilePlaybackSessions(dir.toOkioPath()))
            restored.record(songs[3], 23)
            val next = launch { restored.observe("101") { fail(it) } }
            withTimeout(5000) { while (!restored.ready) delay(5) }
            assertEquals(first.value, restored.value)
            assertFalse(restored.value.enabled)
            assertEquals(LocalPlayHistory(), files.readHistory("guest"))
            assertEquals(LocalPlayHistory(), files.readHistory("102"))
            restored.clear()
            next.cancelAndJoin()
            assertEquals(LocalPlayHistory(enabled = false), files.readHistory("101"))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun capsUniqueSongsByTheirLastPlay() = runBlocking {
        val base = LocalIeyRepository.dailySongs().first()
        val plays = (1L..108L).map { RecentPlay(base.copy(id = it.toULong()), it) }
        val value = LocalPlayHistory().adding(plays).adding(listOf(RecentPlay(plays.first().track, 109)))
        assertEquals(100, value.plays.size)
        assertEquals(listOf(1uL, 108uL, 107uL), value.plays.take(3).map { it.track.id })
        assertEquals(10uL, value.plays.last().track.id)
    }
}

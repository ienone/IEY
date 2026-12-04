package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.*

class PlaybackQualityTest {
    private class Output : RequestedAudioController() {
        override fun setVolume(volume: Float) = Unit
        override suspend fun synchronize(player: PlayerState) = Unit
    }

    @Test
    fun switchingKeepsLatestPauseAndSeekAndUsesResolvedUrlOnce() = runBlocking {
        val song = LocalIeyRepository.dailySongs().first()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality): StreamResolution {
                calls++
                gate.await()
                return LocalIeyRepository.streamInfo(id, quality).copy(url = "https://example.test/$calls")
            }
        }
        val audio = Output()
        val player = PlayerState(repository = repo, audio = audio)
        player.play(song, listOf(song), "daily")
        player.switchQuality(Quality.Hires)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { player.applyQuality(player.qualityChange!!) }
        audio.pause()
        audio.seek(song.id, 42000)
        gate.complete(Unit)
        job.join()
        val next = audio.requests.value!!
        assertFalse(next.play)
        assertEquals(42000L, next.seekMs)
        assertEquals(Quality.Hires, player.stream?.actualQuality)
        assertEquals("https://example.test/1", audio.resolve(player, next.selection)?.second)
        assertEquals("https://example.test/2", audio.resolve(player, next.selection)?.second)
    }

    @Test
    fun unavailableTrialAndDowngradeKeepFullTrackAndShowFeedback() = runBlocking {
        val song = LocalIeyRepository.dailySongs().first()
        val original = LocalIeyRepository.streamInfo(song.id, Quality.Lossless).copy(url = "https://example.test/full")
        var result = original
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality) = result
        }
        val audio = Output()
        val player = PlayerState(repository = repo, audio = audio)
        player.play(song, listOf(song), "daily")
        player.resolved(original)
        val before = audio.requests.value
        for (candidate in listOf(original.copy(availability = Availability.Unavailable),
            original.copy(availability = Availability.TrialOnly, trialRange = TrialRange(0, 30000)),
            original.copy(actualQuality = Quality.Standard))) {
            result = candidate
            player.switchQuality(Quality.Jymaster)
            player.applyQuality(player.qualityChange!!)
            assertSame(before, audio.requests.value)
            assertEquals(original, player.stream)
            assertNotNull(player.qualityMessage)
            assertEquals(Quality.Jymaster, player.preferredQuality)
        }
    }

    @Test
    fun latestChoiceWinsEvenWhenEarlierResolutionReturnsLast() = runBlocking {
        val song = LocalIeyRepository.dailySongs().first()
        val gate = CompletableDeferred<Unit>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality): StreamResolution {
                if (quality == Quality.Hires) gate.await()
                return LocalIeyRepository.streamInfo(id, quality).copy(url = "https://example.test/$quality")
            }
        }
        val audio = Output()
        val player = PlayerState(repository = repo, audio = audio)
        player.play(song, listOf(song), "daily")
        player.syncPlayback(23000, true)
        player.switchQuality(Quality.Hires)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { player.applyQuality(player.qualityChange!!) }
        player.switchQuality(Quality.Standard)
        player.applyQuality(player.qualityChange!!)
        gate.complete(Unit)
        job.join()
        assertEquals(Quality.Standard, player.stream?.actualQuality)
        assertEquals(23000L, audio.requests.value?.seekMs)
        assertTrue(audio.requests.value!!.play)
    }

    @Test
    fun lateResultCannotReplaceAnotherSong() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val gate = CompletableDeferred<Unit>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality): StreamResolution {
                gate.await()
                return LocalIeyRepository.streamInfo(id, quality).copy(url = "https://example.test/old")
            }
        }
        val audio = Output()
        val player = PlayerState(repository = repo, audio = audio)
        player.play(songs.first(), songs, "daily")
        player.switchQuality(Quality.Hires)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { player.applyQuality(player.qualityChange!!) }
        player.play(songs[1], songs, "daily")
        gate.complete(Unit)
        job.join()
        assertEquals(songs[1].id, audio.requests.value?.selection?.id)
        assertNull(player.stream)
    }
}

package studio.iey

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.IeyCore
import studio.iey.bindings.NoHandle
import studio.iey.bindings.PlayRecordEntry
import studio.iey.bindings.PlaybackSnapshot
import studio.iey.bindings.PlaybackState
import studio.iey.bindings.PlaylistDetail as RustDetail
import studio.iey.bindings.PlaylistSummary as RustList
import studio.iey.bindings.QrChallenge
import studio.iey.bindings.QrLoginState
import studio.iey.bindings.TrackSummary as RustTrack
import studio.iey.bindings.UserProfile
import studio.iey.data.*
import studio.iey.navigation.PlayerState

class DesktopBridgeTest {
    @Test
    fun authorizedSessionChangesRecommendations() = runBlocking {
        val song = RustTrack(1u, "新歌", listOf("歌手"), "专辑", null, 8000u)
        val core =
            object : IeyCore(NoHandle) {
                var account: UserProfile? = null

                override fun profile() = account

                override suspend fun personalizedNewSongs(limit: UInt): List<RustTrack> {
                    assertEquals(18u, limit)
                    return listOf(song)
                }

                override suspend fun dailyRecommendSongs() = listOf(song.copy(id = 2u))

                override suspend fun startQrLogin() =
                    object : QrChallenge(NoHandle) {
                        override fun url() = "https://music.163.com/test"
                    }

                override suspend fun pollQrLogin(challenge: QrChallenge): QrLoginState {
                    val profile = UserProfile(3u, "听众", null)
                    account = profile
                    return QrLoginState.Authorized(profile)
                }
            }
        RustIeyRepository(core).use { repo ->
            assertEquals(1uL, repo.dailySongs().single().id)
            repo.startQrLogin()
            assertEquals(LoginStatus.Authorized("听众"), repo.pollQrLogin())
            assertEquals(2uL, repo.dailySongs().single().id)
        }
    }

    @Test
    fun accountFeedsAndHeartWritesUseTheAuthenticatedListener() = runBlocking {
        val first = RustTrack(12u, "潮汐", listOf("南方"), "深蓝", null, 240000u)
        val second = first.copy(id = 13u, name = "回声")
        val list = RustList(55u, "我喜欢的音乐", 2u, null)
        val writes = mutableListOf<Pair<ULong, Boolean>>()
        val core =
            object : IeyCore(NoHandle) {
                override fun profile() = UserProfile(99u, "听众", null)

                override suspend fun userPlaylists(userId: ULong) = listOf(list)

                override suspend fun likelist(userId: ULong): List<ULong> {
                    assertEquals(99uL, userId)
                    return listOf(second.id, first.id)
                }

                override suspend fun playlistDetail(
                    id: ULong,
                    offset: UInt,
                    limit: UInt,
                ): RustDetail {
                    assertEquals(list.id, id)
                    return RustDetail(list, null, 2u, 0u, listOf(first, second))
                }

                override suspend fun recentSongs(limit: UInt) = listOf(first)

                override suspend fun dailyRecommendSongs() = listOf(second)

                override suspend fun userPlayRecord(
                    userId: ULong,
                    week: Boolean,
                ): List<PlayRecordEntry> {
                    assertTrue(week)
                    assertEquals(99uL, userId)
                    return listOf(PlayRecordEntry(first, 7u, 100u))
                }

                override suspend fun likeTrack(songId: ULong, like: Boolean) {
                    writes += songId to like
                }
            }
        RustIeyRepository(core).use { repo ->
            val state = PlayerState(repository = repo)
            state.loadLibrary()
            state.loadStats()
            state.loadDaily()
            assertEquals("听众", state.nickname)
            assertEquals(listOf(second.id, first.id), state.favorites.map { it.id })
            assertEquals(first.id, state.recent.single().id)
            assertEquals(7L, state.stats.ranking.single().plays)
            assertEquals(0L, state.stats.totalSeconds)
            state.countSecond()
            assertEquals(1L, state.stats.totalSeconds)
            state.favorite()
            assertEquals(listOf(second.id to false), writes)
            assertFalse(state.isLiked(second.id))
            assertEquals(1, state.likedCount)
        }
    }

    @Test
    fun switchingAndPausingWhileDecoderIsLoadingUsesLatestRequest() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(2)
        val repo =
            object : IeyRepository by LocalIeyRepository {
                override suspend fun streamInfo(id: ULong, quality: Quality) =
                    LocalIeyRepository.streamInfo(id, quality)
                        .copy(url = "https://example.test/$id")
            }
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val loaded = CopyOnWriteArrayList<String>()
        val played = CopyOnWriteArrayList<String>()
        val engine =
            object : DesktopAudioEngine(NoHandle) {
                var state: PlaybackState = PlaybackState.Idle
                var position = 0uL

                override fun loadUrl(url: String) {
                    loaded += url
                    if (loaded.size == 1) {
                        entered.complete(Unit)
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    state = PlaybackState.Ready
                    position = 0u
                }

                override fun play() {
                    played += loaded.last()
                    state = PlaybackState.Playing
                }

                override fun seekMs(ms: ULong) {
                    state = PlaybackState.Paused
                    position = ms
                }

                override fun snapshot() = PlaybackSnapshot(state, position, 8000u)
            }
        DesktopAudioController(engine).use { audio ->
            val player = PlayerState(repository = repo, audio = audio)
            val sync = launch { audio.synchronize(player) }
            try {
                player.play(songs.first(), songs)
                withTimeout(5000) { entered.await() }
                player.skip(1)
                player.togglePlayback()
                player.seekMs(1234)
                release.countDown()
                withTimeout(5000) { while (player.positionMs != 1234L) delay(10) }
                assertEquals(songs.map { "https://example.test/${it.id}" }, loaded.toList())
                assertTrue(played.isEmpty())
                assertFalse(player.playing)
                assertEquals(songs.last().id, player.stream?.songId)
            } finally {
                release.countDown()
                sync.cancelAndJoin()
            }
        }
    }
}

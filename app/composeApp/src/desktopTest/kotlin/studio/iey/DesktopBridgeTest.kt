@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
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
import studio.iey.bindings.PlaylistSummary as RustList
import studio.iey.bindings.QrChallenge
import studio.iey.bindings.QrLoginState
import studio.iey.bindings.TrackSummary as RustTrack
import studio.iey.bindings.UserProfile
import studio.iey.data.*
import studio.iey.feature.LoginDialog
import studio.iey.navigation.PlayerState
import studio.iey.navigation.isExcerpt

class DesktopBridgeTest {
    @Test
    fun authorizedSessionChangesRecommendations() = runBlocking {
        val song = RustTrack(1u, "新歌", listOf("歌手"), "专辑", null, 8000u, emptyList(), null)
        val core =
            object : IeyCore(NoHandle) {
                var newSongReads = 0
                var account: UserProfile? = null

                override fun profile() = account

                override suspend fun personalizedNewSongs(limit: UInt): List<RustTrack> {
                    newSongReads++
                    assertEquals(18u, limit)
                    return listOf(song)
                }

                override suspend fun todaySelection() = studio.iey.bindings.DailySelection(listOf(song.copy(id = 2u)), emptyMap())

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
            val state = PlayerState(repository = repo)
            state.loadDaily()
            state.loadNewSongs()
            assertEquals(1uL, state.daily.single().id)
            assertEquals(state.daily, state.newSongs)
            assertEquals(1, core.newSongReads)
            repo.startQrLogin()
            assertEquals(LoginStatus.Authorized("听众"), repo.pollQrLogin())
            state.signedIn("听众")
            state.loadDaily()
            state.loadNewSongs()
            assertEquals(2uL, state.daily.single().id)
            assertEquals(1uL, state.newSongs.single().id)
            assertEquals(2, core.newSongReads)
        }
    }

    @Test
    fun credentialMethodsShareSessionPersistenceAndKeepTheOrigin() = runBlocking {
        val listener = UserProfile(1u, "听众", null)
        val actions = mutableListOf<String>()
        val core =
            object : IeyCore(NoHandle) {
                override suspend fun startQrLogin() = object : QrChallenge(NoHandle) {
                    override fun url() = "https://example.invalid/iey-layout-fixture"
                }
                override suspend fun pollQrLogin(challenge: QrChallenge): QrLoginState = awaitCancellation()

                override suspend fun sendLoginCode(phone: String, country: String) {
                    actions += "send/$country/$phone"
                }

                override suspend fun loginPhoneCode(
                    phone: String,
                    country: String,
                    captcha: String,
                ): UserProfile {
                    actions += "code/$country/$phone/$captcha"
                    return listener
                }

                override suspend fun loginPhonePassword(
                    phone: String,
                    country: String,
                    password: String,
                ): UserProfile {
                    actions += "phone/$country/$phone/$password"
                    return listener
                }

                override suspend fun loginEmail(email: String, password: String): UserProfile {
                    actions += "email/$email/$password"
                    return listener
                }

                override fun exportCredentials() = "test-session"
            }
        val saved = mutableListOf<String>()
        RustIeyRepository(core, saved::add).use { repo ->
            for ((method, identity) in
                listOf("验证码" to "12345", "密码" to "12345", "密码" to "user@example.test")) {
                val state = PlayerState(expanded = 1f, repository = repo)
                state.open("liked")
                val origin = state.stack.toList()
                state.favorite(LocalIeyRepository.dailySongs().first())
                assertTrue(state.loginVisible)
                val width = if (identity.contains('@')) 390 else 1100
                val scene =
                    ImageComposeScene(
                        width,
                        780,
                        content = { studio.iey.theme.IeyTheme(state.appPalette.palette, true, true) { if (state.loginVisible) LoginDialog(state) } },
                    )
                try {
                    fun render() {
                        scene.render(System.nanoTime()).close()
                    }
                    fun nodes() =
                        scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
                    fun tag(value: String) =
                        nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                    fun click(text: String) {
                        val node =
                            nodes().single {
                                it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t ->
                                    t.text == text
                                }
                            }
                        scene.sendPointerEvent(PointerEventType.Press, node.boundsInWindow.center)
                        scene.sendPointerEvent(PointerEventType.Release, node.boundsInWindow.center)
                        render()
                    }
                    fun fill(field: String, value: String) {
                        assertTrue(
                            tag(field)
                                .config[SemanticsActions.SetText]
                                .action!!
                                .invoke(AnnotatedString(value))
                        )
                        render()
                    }
                    fun until(done: () -> Boolean) {
                        val deadline = System.nanoTime() + 5_000_000_000L
                        do {
                            render()
                            if (done()) return
                            check(System.nanoTime() < deadline) { "登录表单等待超时" }
                            Thread.sleep(10)
                        } while (true)
                    }
                    render()
                    click(method)
                    if (width > 600) {
                        until { nodes().any { "网易云音乐登录二维码" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } }
                        val scan = tag("login-scan").boundsInWindow
                        val form = tag("login-form").boundsInWindow
                        assertEquals(scan.top, form.top, 1f)
                        assertEquals(scan.bottom, tag("login-submit").boundsInWindow.bottom, 1f)
                        assertTrue(scan.right < form.left)
                    }
                    System.getProperty("iey.qa")?.let { dir ->
                        val variant = if (width < 600) "compact" else if (method == "验证码") "sms" else "password"
                        scene.render(System.nanoTime() + 500_000_000L).use { image ->
                            image.encodeToData()!!.use { data ->
                                java.io.File(dir, "login-$variant.png").apply { parentFile.mkdirs() }.writeBytes(data.bytes)
                            }
                        }
                    }
                    fill("login-account", identity)
                    val sms = method == "验证码"
                    if (sms) {
                        click("获取验证码")
                        until {
                            nodes().any {
                                it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t ->
                                    "后重发" in t.text
                                }
                            }
                        }
                        assertTrue(saved.isEmpty())
                    }
                    fill("login-secret", if (sms) "1234" else "test")
                    assertTrue(
                        tag("login-submit").config[SemanticsActions.OnClick].action!!.invoke()
                    )
                    until { !state.loginVisible }
                    assertEquals(origin, state.stack.toList())
                    assertEquals(1f, state.expansionTarget)
                    assertEquals("听众", state.nickname)
                } finally {
                    scene.close()
                }
            }
            assertEquals(
                listOf(
                    "send/86/12345",
                    "code/86/12345/1234",
                    "phone/86/12345/test",
                    "email/user@example.test/test",
                ),
                actions,
            )
            assertEquals(List(3) { "test-session" }, saved)
        }
    }

    @Test
    fun accountFeedsAndHeartWritesUseTheAuthenticatedListener() = runBlocking {
        val first = RustTrack(12u, "潮汐", listOf("南方"), "深蓝", null, 240000u, emptyList(), null)
        val second = first.copy(id = 13u, name = "回声")
        val list = RustList(id = 55u, name = "我喜欢的音乐", trackCount = 2u, coverUrl = null, specialType = 5u,
            creatorId = 99uL, creatorName = "听众", subscribed = false)
        val writes = mutableListOf<Pair<ULong, Boolean>>()
        val playlistWrites = mutableListOf<Pair<ULong, Boolean>>()
        val core =
            object : IeyCore(NoHandle) {
                override fun profile() = UserProfile(99u, "听众", null)

                override suspend fun userPlaylists(userId: ULong) = listOf(list,
                    list.copy(id = 56u, specialType = 0u), list.copy(id = 57u, specialType = 0u, creatorId = 28u, creatorName = "作者"),
                    list.copy(id = 58u, specialType = 0u, creatorId = null, subscribed = true))

                override suspend fun likelist(userId: ULong): List<ULong> {
                    assertEquals(99uL, userId)
                    return listOf(second.id, 999999uL, first.id)
                }

                override suspend fun togetherTracks(owner: ULong, ids: List<ULong>): List<RustTrack> {
                    assertEquals(99uL, owner)
                    assertEquals(listOf(second.id, 999999uL, first.id), ids)
                    return listOf(first, second)
                }

                override suspend fun recentHistory(limit: UInt) = listOf(studio.iey.bindings.RecentPlay(first, 1_796_042_400_000L))

                override suspend fun todaySelection() = studio.iey.bindings.DailySelection(listOf(second), emptyMap())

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
                override suspend fun setPlaylistSaved(playlistId: ULong, saved: Boolean) {
                    if (playlistId == 60uL) error("service unavailable")
                    playlistWrites += playlistId to saved
                }
            }
        RustIeyRepository(core).use { repo ->
            val state = PlayerState(repository = repo)
            state.loadLibrary()
            state.loadStats()
            state.loadDaily()
            assertEquals("听众", state.nickname)
            assertEquals(listOf(studio.iey.data.PlaylistKind.Created, studio.iey.data.PlaylistKind.Saved,
                studio.iey.data.PlaylistKind.Saved), state.libraryPlaylists.map { it.libraryKind })
            assertEquals(listOf(second.id, first.id), state.favorites.map { it.id })
            assertEquals(first.id, state.recent.single().id)
            assertEquals(1_796_042_400_000L, state.recentHistory.single().playedAtMs)
            assertEquals(7L, state.stats.ranking.single().plays)
            assertEquals(0L, state.stats.totalSeconds)
            state.countSecond()
            assertEquals(1L, state.stats.totalSeconds)
            state.favorite()
            assertEquals(listOf(second.id to false), writes)
            assertFalse(state.isLiked(second.id))
            assertTrue(state.isLiked(999999uL))
            assertEquals(2, state.likedCount)
            val own = state.libraryPlaylists.first()
            state.savePlaylist(own, false)
            assertTrue(playlistWrites.isEmpty())
            val other = own.copy(id = 59u, libraryKind = null, creatorName = "作者")
            state.savePlaylist(other, true)
            state.savePlaylist(other, true)
            assertTrue(state.isPlaylistSaved(other))
            assertEquals(studio.iey.data.PlaylistKind.Saved, state.libraryPlaylists.last().libraryKind)
            state.savePlaylist(other, false)
            assertFalse(state.isPlaylistSaved(other))
            assertEquals(listOf(59uL to true, 59uL to false), playlistWrites)
            val unavailable = other.copy(id = 60u)
            state.savePlaylist(unavailable, true)
            assertFalse(state.isPlaylistSaved(unavailable))
            assertNull(state.changingPlaylist)
            assertTrue(state.notice?.message.orEmpty().contains("失败"))
        }
    }

    @Test
    fun anOldRecommendationCannotRestoreTheQueueAfterLogout() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val core = object : IeyCore(NoHandle) {
            var name: UserProfile? = UserProfile(9u, "听众", null)
            override fun profile() = name
            override fun logout() { name = null }
            override suspend fun todaySelection(): studio.iey.bindings.DailySelection {
                entered.complete(Unit)
                finish.await()
                return studio.iey.bindings.DailySelection(listOf(RustTrack(12u, "旧推荐", listOf("歌手"), "专辑", null, 8000u, emptyList(), null)), emptyMap())
            }
        }
        RustIeyRepository(core).use { repo ->
            val player = PlayerState(repository = repo)
            player.signedIn("听众")
            val oldLoad = launch { player.loadDaily() }
            withTimeout(5000) { entered.await() }
            player.signOut()
            finish.complete(Unit)
            oldLoad.join()
            assertTrue(player.daily.isEmpty() && player.upcoming.isEmpty())
            assertNull(player.track)
            assertNull(player.nickname)
        }
    }

    @Test
    fun closingDuringStreamResolutionCannotReopenTheOutputDevice() = runBlocking {
        val requested = CompletableDeferred<Unit>()
        val resolved = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val calls = CopyOnWriteArrayList<String>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality): StreamResolution {
                requested.complete(Unit)
                withContext(NonCancellable) { resolved.await() }
                returned.complete(Unit)
                return LocalIeyRepository.streamInfo(id, quality).copy(url = "file:///music")
            }
        }
        val engine = object : DesktopAudioEngine(NoHandle) {
            override fun setEqualizer(bands: List<Byte>, balance: Byte) = Unit
            override fun snapshot() = PlaybackSnapshot(PlaybackState.Idle, 0u, null)
            override fun setVolume(volume: Float) { calls += "volume" }
            override fun loadUrl(url: String) { calls += "load" }
        }
        val audio = DesktopAudioController(engine)
        val s = PlayerState(repository = repo, audio = audio)
        val sync = launch { audio.synchronize(s) }
        try {
            val songs = LocalIeyRepository.dailySongs()
            s.play(songs.first(), songs)
            withTimeout(5000) { requested.await() }
            audio.close()
            audio.setVolume(.4f)
            resolved.complete(Unit)
            withTimeout(5000) { returned.await() }
            assertNull(audio.waveform(songs.first().id))
            sync.cancelAndJoin()
            assertTrue(calls.isEmpty(), calls.toString())
            assertNull(s.playbackError)
        } finally {
            resolved.complete(Unit)
            sync.cancelAndJoin()
            audio.close()
        }
    }

    @Test
    fun aStalledMediaResponseDoesNotBlockTheNextSong() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(3)
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality) =
                LocalIeyRepository.streamInfo(id, quality).copy(url = "https://example.test/$id")
        }
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val audio = DesktopAudioController {
            object : DesktopAudioEngine(NoHandle) {
                override fun setEqualizer(bands: List<Byte>, balance: Byte) = Unit
                @Volatile var state: PlaybackState = PlaybackState.Idle
                override fun loadUrl(url: String) {
                    if (url.endsWith("/${songs.first().id}")) {
                        entered.complete(Unit)
                        release.await(8, TimeUnit.SECONDS)
                        error("timeout: receive response")
                    }
                    if (url.endsWith("/${songs[1].id}")) error("timeout: receive response")
                    state = PlaybackState.Ready
                }
                override fun play() { state = PlaybackState.Playing }
                override fun pause() { state = PlaybackState.Paused }
                override fun snapshot() = PlaybackSnapshot(state, 0u, 8000u)
            }
        }
        audio.use {
            val player = PlayerState(repository = repo, audio = audio)
            val sync = launch { audio.synchronize(player) }
            try {
                player.play(songs.first(), songs)
                withTimeout(5000) { entered.await() }
                player.play(songs.last(), songs)
                withTimeout(3000) { while (!player.playing) delay(10) }
                assertEquals(songs.last().id, player.stream?.songId)
                release.countDown()
                delay(100)
                assertNull(player.playbackError)
                assertTrue(player.playing)

                player.play(songs[1], songs)
                withTimeout(5000) { while (player.playbackError == null) delay(10) }
                player.skip(1)
                withTimeout(3000) { while (!player.playing) delay(10) }
                assertEquals(songs.last().id, player.track?.id)
                assertNull(player.playbackError)
            } finally {
                release.countDown()
                sync.cancelAndJoin()
            }
        }
    }

    @Test
    fun retryPreservesASeekThatTheDecoderNeverAcknowledged() = runBlocking {
        val song = LocalIeyRepository.dailySongs().first()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun streamInfo(id: ULong, quality: Quality) =
                LocalIeyRepository.streamInfo(id, quality).copy(url = "https://example.test/$id")
        }
        val retried = CompletableDeferred<ULong>()
        val engine = object : DesktopAudioEngine(NoHandle) {
            var failed = false
            var state: PlaybackState = PlaybackState.Idle
            override fun setEqualizer(bands: List<Byte>, balance: Byte) = Unit
            override fun loadUrl(url: String) { state = PlaybackState.Ready }
            override fun play() { state = PlaybackState.Playing }
            override fun pause() { state = PlaybackState.Paused }
            override fun snapshot() = PlaybackSnapshot(state, 500u, 8000u)
            override fun seekMs(ms: ULong) {
                if (!failed) {
                    failed = true
                    error("connection timeout")
                }
                retried.complete(ms)
            }
        }
        DesktopAudioController(engine).use { audio ->
            val player = PlayerState(repository = repo, audio = audio)
            val sync = launch { audio.synchronize(player) }
            try {
                player.play(song, listOf(song))
                withTimeout(5000) { while (!player.playing || player.positionMs != 500L) delay(10) }
                player.seekMs(4200)
                assertEquals(4200uL, withTimeout(5000) { retried.await() })
            } finally {
                sync.cancelAndJoin()
            }
        }
    }

    @Test
    fun trialClockDistinguishesAnExcerptFromAFullOrUnknownDuration() {
        val trial = TrialRange(30_000, 50_000)
        assertTrue(trial.isExcerpt(20_000))
        assertTrue(trial.isExcerpt(21_000))
        assertFalse(trial.isExcerpt(21_001))
        assertFalse(trial.isExcerpt(50_000))
        assertFalse(trial.isExcerpt(null))
        assertFalse(trial.isExcerpt(-1))
    }

    @Test
    fun replayInvalidatesOldLoadsWhileRepeatedSeeksKeepTheDecoder() {
        DesktopAudioController { error("No decoder needed") }.use { audio ->
            audio.playFrom(7u, 100)
            val first = checkNotNull(audio.requests.value)
            audio.pause()
            audio.seek(7u, 100)
            audio.seek(7u, 100)
            val paused = checkNotNull(audio.requests.value)
            assertSame(first.selection, paused.selection)
            assertFalse(paused.play)
            assertEquals(2L, paused.seekVersion)
            audio.play(7u)
            assertNotSame(first.selection, audio.requests.value?.selection)
            audio.stop()
            assertNull(audio.requests.value)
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
                override fun setEqualizer(bands: List<Byte>, balance: Byte) = Unit
                @Volatile var state: PlaybackState = PlaybackState.Idle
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

                override fun pause() { state = PlaybackState.Paused }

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
                player.togglePlayback()
                withTimeout(5000) { while (!player.playing) delay(10) }
                audio.stop()
                withTimeout(5000) { while (engine.state != PlaybackState.Paused) delay(10) }
                assertNull(audio.waveform(songs.last().id))
            } finally {
                release.countDown()
                sync.cancelAndJoin()
            }
        }
    }
}

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import androidx.navigationevent.compose.*
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.net.URI
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.IeyCore
import studio.iey.bindings.PlaybackState
import studio.iey.data.*
import studio.iey.feature.LocalMusicLinks
import studio.iey.navigation.*

// Run with :composeApp:liveNeteaseTest. The default desktopTest is completely offline.
class LiveNeteaseTest {

    @Test
    fun catalogAndLyrics() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            val list = repo.personalizedPlaylists().first()
            val detail = repo.playlistDetail(list.id)
            assertEquals(list.id, detail.summary.id)
            assertEquals(minOf(50, detail.totalTracks), detail.tracks.size)
            assertTrue(detail.tracks.isNotEmpty())
            val result = repo.search("海阔天空", limit = 3)
            assertTrue(result.tracks.isNotEmpty() && result.playlists.isNotEmpty())
            val lyrics = repo.lyrics(418603077uL)
            val words = lyrics.lines.flatMap { it.words }
            assertTrue(words.any { it.durationMs > 0 && it.startMs > 0 })
            println(
                "歌单详情「${list.name}」 ${detail.tracks.size}/${detail.totalTracks}；搜索「海阔天空」 ${result.tracks.size} 首 / ${result.playlists.size} 张；YRC ${lyrics.lines.size} 行 / ${words.size} 个逐字时间片"
            )
        }
    }

    @Test
    fun liveOfficialChartsResolveTheirActualPreviews() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            val charts = repo.toplists()
            assertEquals(listOf("飙升榜", "新歌榜", "热歌榜", "原创榜"), charts.map { it.playlist.name })
            assertTrue(charts.all { it.tracks.size == 3 && !it.playlist.coverUrl.isNullOrBlank() })
            for (chart in charts) {
                val detail = repo.playlistDetail(chart.playlist.id, 0, 3)
                assertEquals(
                    chart.tracks.map { it.id to it.name },
                    detail.tracks.map { it.id to it.name },
                )
            }
            assertTrue(repo.recentSongs().isEmpty())
            assertNull(repo.playStats())
        }
    }

    @Test
    fun loginQrCanBeReadFromProfilePage() {
        RustIeyRepository(IeyCore()).use { repo ->
            DesktopAudioController().use { audio ->
                val player = PlayerState(root = Tab.Profile, repository = repo, audio = audio).apply { open("settings") }
                val scene = appScene(player)
                try {
                    scene.awaitFrame { player.verses != null || player.lyricsFailed }
                    val login =
                        scene
                            .findNode {
                                it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text
                                    ->
                                    text.text == "登录网易云"
                                }
                            }!!
                            .boundsInRoot
                            .center
                    scene.sendPointerEvent(PointerEventType.Press, login)
                    scene.sendPointerEvent(PointerEventType.Release, login)
                    fun qrBounds() =
                        scene
                            .findNode {
                                "网易云音乐登录二维码" in
                                    it.config
                                        .getOrNull(SemanticsProperties.ContentDescription)
                                        .orEmpty()
                            }
                            ?.boundsInRoot
                    // Wait for the generated QR to be painted above the source page.
                    scene.awaitFrame {
                        val bounds = qrBounds() ?: return@awaitFrame false
                        val frame = scene.capture()
                        frame.getRGB(bounds.left.roundToInt() + 2, bounds.top.roundToInt() + 2) ==
                            Color.White.toArgb()
                    }
                    val frame = scene.capture()
                    val bounds = qrBounds()!!
                    val w = bounds.width.roundToInt()
                    val h = bounds.height.roundToInt()
                    val pixels =
                        frame.getRGB(
                            bounds.left.roundToInt(),
                            bounds.top.roundToInt(),
                            w,
                            h,
                            null,
                            0,
                            w,
                        )
                    val decoded =
                        QRCodeReader()
                            .decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels))))
                    val uri = URI(decoded.text)
                    assertEquals("music.163.com", uri.host)
                    assertTrue(uri.query.orEmpty().contains("codekey="))
                    assertEquals(LoginStatus.WaitingScan, runBlocking { repo.pollQrLogin() })
                    fun clickText(text: String) {
                        val node =
                            checkNotNull(
                                scene.findNode { node ->
                                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                                        it.text == text
                                    }
                                }
                            ) {
                                "未找到 $text"
                            }
                        val point = node.boundsInWindow.center
                        scene.sendPointerEvent(PointerEventType.Press, point)
                        scene.sendPointerEvent(PointerEventType.Release, point)
                        scene.render(System.nanoTime()).close()
                    }
                    fun closeDialog() {
                        val node =
                            checkNotNull(
                                scene.findNode {
                                    "关闭登录" in
                                        it.config
                                            .getOrNull(SemanticsProperties.ContentDescription)
                                            .orEmpty()
                                }
                            )
                        scene.sendPointerEvent(PointerEventType.Press, node.boundsInWindow.center)
                        scene.sendPointerEvent(PointerEventType.Release, node.boundsInWindow.center)
                        scene.awaitFrame { !player.loginVisible }
                    }
                    fun contains(text: String) =
                        scene.findNode { node ->
                            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                                it.text == text
                            }
                        } != null
                    scene.awaitFrame { contains("验证码") && contains("获取验证码") }
                    fun enterText(tag: String, value: String) {
                        val input = scene.tagged(tag).config[SemanticsActions.SetText].action!!
                        check(input(androidx.compose.ui.text.AnnotatedString(value)))
                        scene.render(System.nanoTime()).close()
                    }
                    clickText("+86")
                    scene.awaitFrame { contains("中国香港") }
                    enterText("region-search", "+852")
                    scene.awaitFrame { contains("中国香港") && !contains("中国澳门") }
                    clickText("中国香港")
                    scene.awaitFrame { contains("+852") && !contains("搜索国家、地区或区号") }
                    clickText("密码")
                    scene.awaitFrame { contains("手机号或网易邮箱") && qrBounds() != null }
                    val passwordTabSettled = System.nanoTime() + 500_000_000L
                    scene.awaitFrame { System.nanoTime() >= passwordTabSettled }
                    enterText("login-account", "user@example.test")
                    scene.awaitFrame { !contains("+852") }
                    enterText("login-account", "12345678")
                    scene.awaitFrame { contains("+852") }
                    clickText("验证码")
                    scene.awaitFrame { contains("+852") && contains("获取验证码") }
                    closeDialog()
                    assertEquals(listOf(Tab.Profile.name, "settings"), player.stack.toList())

                    player.selectTab(Tab.Home)
                    scene.awaitFrame { contains("登录看每日推荐") }
                    for (entry in listOf("登录看每日推荐", "登录")) {
                        val settledAfter = System.nanoTime() + 500_000_000L
                        scene.awaitFrame { System.nanoTime() >= settledAfter }
                        println("从「$entry」打开")
                        clickText(entry)
                        scene.awaitFrame { player.loginVisible && contains("验证码") }
                        closeDialog()
                        assertEquals(listOf(Tab.Home.name), player.stack.toList())
                    }
                    println("双栏同时显示，真实二维码可解码，可搜索和选择网易云区号，三个入口原地打开和关闭")
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test
    fun desktopTransport() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            val songs = mutableListOf<TrackSummary>()
            for (song in repo.search("海阔天空", limit = 10).tracks.distinctBy { it.id }) {
                if (repo.streamInfo(song.id).availability == Availability.Playable) songs += song
                if (songs.size == 2) break
            }
            assertEquals(2, songs.size, "需要两首完整可播放的曲目")
            val engine = DesktopAudioEngine()
            DesktopAudioController(engine).use { audio ->
                engine.setVolume(0f)
                val player = PlayerState(repository = repo, audio = audio)
                val sync = launch { audio.synchronize(player) }
                suspend fun awaitState(condition: () -> Boolean) =
                    withTimeout(45_000) {
                        while (!condition()) {
                            assertNull(player.playbackError)
                            delay(25)
                        }
                    }
                try {
                    player.play(songs.first(), songs)
                    awaitState { player.playing && player.positionMs > 200 }
                    player.togglePlayback()
                    awaitState { !player.playing }
                    val paused = player.positionMs
                    delay(450)
                    assertEquals(paused, player.positionMs)
                    assertEquals(PlaybackState.Paused, engine.snapshot().state)
                    assertEquals(paused.toULong(), engine.snapshot().positionMs)
                    player.seekMs(2300)
                    awaitState { player.positionMs == 2300L }
                    assertEquals(2300uL, engine.snapshot().positionMs)
                    player.togglePlayback()
                    awaitState { player.playing && player.positionMs > 2500 }
                    val resumed = player.positionMs
                    player.skip(1)
                    awaitState {
                        player.stream?.songId == songs.last().id &&
                            player.playing &&
                            player.positionMs > 0
                    }
                    println(
                        "CoreAudio  ${songs.first().id} 暂停 ${paused}ms，Seek 2300ms，恢复 ${resumed}ms，切至 ${songs.last().id} 后 ${player.positionMs}ms"
                    )
                } finally {
                    sync.cancelAndJoin()
                }
            }
        }
    }

    private fun appScene(player: PlayerState) =
        ImageComposeScene(1440, 900, coroutineContext = Dispatchers.Unconfined) {
            val owner = rememberNavigationEventDispatcherOwner(parent = null)
            CompositionLocalProvider(
                LocalNavigationEventDispatcherOwner provides owner,
                LocalMusicLinks provides desktopMusicLinks(),
            ) { IeyApp(player) }
        }

    private fun ImageComposeScene.capture(): BufferedImage =
        render(System.nanoTime()).use { image ->
            image.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
        }

    private fun ImageComposeScene.awaitFrame(ready: () -> Boolean) {
        val deadline = System.nanoTime() + 45_000_000_000L
        do {
            render(System.nanoTime()).close()
            if (ready()) return
            check(System.nanoTime() < deadline) { "页面加载超时" }
            Thread.sleep(40)
        } while (true)
    }

    private fun ImageComposeScene.findNode(matches: (SemanticsNode) -> Boolean): SemanticsNode? {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (matches(node)) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        return semanticsOwners.firstNotNullOfOrNull { find(it.unmergedRootSemanticsNode) }
    }

    private fun ImageComposeScene.tagged(tag: String) =
        checkNotNull(findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag }) {
            "找不到控件 $tag"
        }
}

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntSize
import androidx.navigationevent.compose.*
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import okio.Path.Companion.toOkioPath
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.IeyCore
import studio.iey.bindings.PlaybackState
import studio.iey.data.*
import studio.iey.feature.sleeve
import studio.iey.feature.artistCoverTop
import studio.iey.feature.LocalMusicLinks
import studio.iey.feature.MusicLinkAction
import studio.iey.navigation.*
import studio.iey.theme.ambientScheme

// Run with :composeApp:liveNeteaseTest. The default desktopTest is completely offline.
class LiveNeteaseTest {
    private val ui = java.util.concurrent.Executor(javax.swing.SwingUtilities::invokeLater).asCoroutineDispatcher()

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
    fun liveChartHoverScreenshot() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val releaseCatalog = CompletableDeferred<Unit>()
            val source = object : IeyRepository by repo {
                override suspend fun chartCatalog(): List<PlaylistSummary> {
                    releaseCatalog.await()
                    return repo.chartCatalog()
                }
            }
            val player = PlayerState(root = Tab.Discover, repository = source)
            val scene = appScene(player, context = ui)
            suspend fun save(name: String) {
                val settle = System.nanoTime() + 800_000_000L
                scene.awaitUiFrame { System.nanoTime() >= settle }
                check(ImageIO.write(scene.capture(), "png", File(output, "discover-chart-$name.png")))
            }
            try {
                scene.awaitUiFrame {
                    player.playlists.size >= 5 && player.playlists.take(5).all { player.trackPalette(it.sleeve) != null }
                }
                scene.artwork("chart-loading")
                save("loading")
                releaseCatalog.complete(Unit)
                scene.awaitUiFrame {
                    player.charts.size == 4 && player.charts.all { player.trackPalette(it.playlist.sleeve) != null }
                }
                val selected = player.charts[1]
                val hovered = player.charts[2]
                val tab = scene.artwork("chart-tab-${selected.playlist.id}")
                check(tab.config[SemanticsActions.OnClick].action!!.invoke())
                scene.awaitUiFrame {
                    val tracks = selected.preview?.tracks.orEmpty()
                    tracks.size == 3 && tracks.all { player.trackPalette(it.sleeve) != null }
                }
                scene.hoverChart(hovered.playlist.id)
                scene.awaitUiFrame {
                    scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == "chart-open-${hovered.playlist.id}" } != null
                }
                assertTrue(scene.artwork("chart-tab-${selected.playlist.id}").config[SemanticsProperties.Selected])
                save("hover")
            } finally {
                scene.close()
            }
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
                    val directory = File(System.getProperty("iey.qa"))
                    ImageIO.write(scene.capture(), "png", File(directory, "live_login_phone.png"))
                    fun enterText(tag: String, value: String) {
                        val input = scene.artwork(tag).config[SemanticsActions.SetText].action!!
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
                    ImageIO.write(
                        scene.capture(),
                        "png",
                        File(directory, "live_login_password.png"),
                    )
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

    @Test
    fun homeScreenshot() {
        RustIeyRepository(IeyCore()).use { repo ->
            DesktopAudioController().use { audio ->
                val player = PlayerState(repository = repo, audio = audio)
                val scene = appScene(player)
                try {
                    scene.awaitFrame { player.daily.isNotEmpty() && player.playlists.isNotEmpty() }
                    // Keep the visual reference stable when the live recommendations rotate.
                    val snow =
                        player.daily.firstOrNull { it.name == "心动一半" && "Gareth.T" in it.artists }
                            ?: runBlocking { repo.search("心动一半 Gareth.T").tracks }
                                .first { it.name == "心动一半" && "Gareth.T" in it.artists }
                    // Populate the visitor's recent list through actual audio playback.
                    for (candidate in player.daily.filter { it.id != snow.id }) {
                        player.play(candidate, player.daily, "daily")
                        scene.awaitFrame {
                            player.recent.any { it.id == candidate.id } ||
                                player.playbackError != null
                        }
                        if (player.recent.size >= 3) break
                    }
                    check(player.recent.size >= 3)
                    player.play(
                        snow,
                        if (snow in player.daily) player.daily else listOf(snow) + player.daily,
                        "daily",
                    )
                    scene.awaitFrame {
                        player.recent.firstOrNull()?.id == snow.id && player.sampledPalette != null
                    }
                    player.togglePlayback()
                    scene.awaitFrame { !player.playing }
                    val palette = checkNotNull(player.sampledPalette)
                    val scheme = ambientScheme(palette, dark = true)
                    val day = ambientScheme(palette, dark = false)
                    println(
                        "雪景 ${snow.name} ${palette.colors.map { it.hex() }} primary=${scheme.primary.hex()}"
                    )
                    for (colors in listOf(scheme, day)) {
                        assertTrue(contrast(colors.onPrimary, colors.primary) >= 4.5f)
                        assertTrue(contrast(colors.onSecondaryContainer, colors.secondaryContainer) >= 4.5f)
                    }
                    verifyAmbientContrast(snow.name, palette)
                    println(
                        "推荐歌单 ${player.playlists.size} 张，推荐新歌 ${player.daily.size} 首，首曲「${player.daily.first().name}」"
                    )
                    val list = player.playlists.first()
                    val preview = runBlocking { repo.playlistDetail(list.id, 0, 5) }
                    scene.awaitFrame {
                        preview.tracks.all {
                            player.trackPalette(it.sleeve) != null &&
                                scene.findNode { node ->
                                    node.config.getOrNull(SemanticsProperties.TestTag) ==
                                        "track-row-${it.id}"
                                } != null
                        } && player.recent.take(2).all { player.trackPalette(it.sleeve) != null }
                    }
                    val hoveredSong = player.recent[1]
                    val hover = scene.artwork("track-row-${hoveredSong.id}").boundsInRoot
                    val point =
                        androidx.compose.ui.geometry.Offset(
                            hover.left + hover.width * .65f,
                            hover.center.y,
                        )
                    val accent = checkNotNull(player.trackPalette(hoveredSong.sleeve)).c0
                    fun distanceFromArtwork(frame: BufferedImage): Float {
                        val pixel = Color(frame.getRGB(point.x.toInt(), point.y.toInt()))
                        return abs(pixel.red - accent.red) +
                            abs(pixel.green - accent.green) +
                            abs(pixel.blue - accent.blue)
                    }
                    val idle = distanceFromArtwork(scene.capture())
                    scene.sendPointerEvent(PointerEventType.Move, point, type = PointerType.Mouse)
                    val entered = System.nanoTime()
                    scene.awaitFrame {
                        System.nanoTime() - entered >= 500_000_000L &&
                            distanceFromArtwork(scene.capture()) < idle
                    }
                    val covers = buildMap {
                        player.daily.take(3).forEachIndexed { index, track ->
                            put("hero-cover-$index", track.coverUrl!!)
                        }
                        put("travel-sleeve", snow.coverUrl!!)
                        player.playlists.take(6).forEach { put("rail-art-${it.id}", it.coverUrl!!) }
                    }
                    scene.render(System.nanoTime()).close()
                    val sources = covers.mapValues { (tag, url) -> scene.cdnCover(tag, url) }
                    val deadline = System.nanoTime() + 30_000_000_000L
                    while (true) {
                        val frame = scene.capture()
                        val errors =
                            sources.mapValues { (tag, source) ->
                                coverError(
                                    frame,
                                    scene.artwork(tag),
                                    source,
                                    tag.startsWith("hero-") || tag.startsWith("deck-"),
                                )
                            }
                        // The sleeve and theme animate independently. Read the opaque
                        // transport fill to wait for the extracted theme to reach the screen.
                        val dailyButton =
                            scene
                                .findNode {
                                    it.config.getOrNull(SemanticsProperties.TestTag) == "daily-play"
                                }!!
                                .boundsInRoot
                        fun matches(x: Float, y: Float, target: Color): Boolean {
                            val pixel = frame.getRGB(x.roundToInt(), y.roundToInt())
                            return listOf(16, 8, 0).all { shift ->
                                abs(
                                    (pixel shr shift and 255) - (target.toArgb() shr shift and 255)
                                ) <= 2
                            }
                        }
                        val queueButton =
                            scene
                                .findNode {
                                    "待播队列" in
                                        it.config
                                            .getOrNull(SemanticsProperties.ContentDescription)
                                            .orEmpty()
                                }!!
                                .boundsInRoot
                        val background = Color(frame.getRGB(frame.width / 2, frame.height - 5))
                        val global = ambientScheme(player.appPalette.palette, player.dark)
                        val settled =
                            matches(dailyButton.left + 11, dailyButton.center.y, global.primary) &&
                                matches(
                                    queueButton.center.x - 12,
                                    queueButton.center.y,
                                    scheme.surfaceContainerHigh,
                                ) &&
                                matches(
                                    frame.width / 2f,
                                    frame.height - 5f,
                                    global.surfaceContainerLow,
                                ) &&
                                matches(
                                    dailyButton.right + 12,
                                    dailyButton.center.y,
                                    global.surface,
                                )
                        if (settled && errors.values.all { it < 16 }) {
                            val file =
                                File(
                                    System.getProperty("iey.qa"),
                                    "live_netease_expanded_dark_home.png",
                                )
                            file.parentFile.mkdirs()
                            assertTrue(ImageIO.write(frame, "png", file))
                            covers.forEach { (tag, url) ->
                                println(
                                    "$tag  $url  RGB 平均绝对误差 %.2f/255".format(errors.getValue(tag))
                                )
                            }
                            println(
                                "首页实拍 ${frame.width} × ${frame.height}  外框底色 ${background.hex()}  $file"
                            )
                            break
                        }
                        check(System.nanoTime() < deadline) {
                            "封面误差 $errors  主题已就绪 $settled  背景 ${background.hex()}"
                        }
                        Thread.sleep(80)
                    }
                    val scroll =
                        scene.artwork("home-scroll").config[SemanticsActions.ScrollBy].action!!
                    assertTrue(scroll.invoke(0f, 1600f))
                    val deckTag = "deck-cover-${list.id}"
                    val original = scene.cdnCover(deckTag, checkNotNull(list.coverUrl))
                    assertEquals(5, preview.tracks.size)
                    scene.awaitFrame {
                        val frame = scene.capture()
                        val art = scene.artwork(deckTag)
                        val deck = scene.artwork("playlist-deck").boundsInRoot
                        val viewport = scene.artwork("page-viewport").boundsInRoot
                        val panel = scene.artwork("playlist-preview").boundsInRoot
                        val rows =
                            scene.artwork("playlist-preview").subtree().filter {
                                it.config
                                    .getOrNull(SemanticsProperties.TestTag)
                                    ?.startsWith("track-row-") == true
                            }
                        val visible =
                            deck.top >= viewport.top &&
                                deck.bottom <= viewport.bottom &&
                                art.boundsInRoot.width == 248f &&
                                art.boundsInRoot.height == 248f &&
                                deck.right < panel.left &&
                                panel.top == deck.top &&
                                rows.size == 5 &&
                                rows.zip(preview.tracks).all { (row, track) ->
                                    row.config[SemanticsProperties.TestTag] ==
                                        "track-row-${track.id}" && row.boundsInRoot.height == 56f
                                }
                        if (
                            visible && coverError(frame, art, original, blurredBottom = true) < 16
                        ) {
                            ImageIO.write(
                                frame,
                                "png",
                                File(
                                    System.getProperty("iey.qa"),
                                    "expanded_dark_home_playlists.png",
                                ),
                            )
                        } else false
                    }
                    player.selectTab(Tab.Discover)
                    scene.awaitFrame {
                        player.charts.size == 4 &&
                            scene.findNode {
                                it.config.getOrNull(SemanticsProperties.TestTag) ==
                                    "chart-art-${player.charts.last().playlist.id}"
                            } != null
                    }
                    val chartCovers =
                        player.charts.associate { chart ->
                            val tag = "chart-art-${chart.playlist.id}"
                            tag to scene.cdnCover(tag, checkNotNull(chart.playlist.coverUrl))
                        }
                    scene.awaitFrame {
                        val frame = scene.capture()
                        if (
                            chartCovers.all { (tag, source) ->
                                coverError(
                                    frame,
                                    scene.artwork(tag),
                                    source,
                                    tag.startsWith("hero-") || tag.startsWith("deck-"),
                                ) < 16
                            }
                        ) {
                            ImageIO.write(
                                frame,
                                "png",
                                File(
                                    System.getProperty("iey.qa"),
                                    "live_netease_expanded_dark_discover.png",
                                ),
                            )
                        } else false
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test
    fun accountPreview() {
        val stored = checkNotNull(desktopLoginStore.read()) { "请先在 IEY 桌面端登录" }
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = runBlocking { repo.restoreSession(stored) }
            val engine = DesktopAudioEngine()
            DesktopAudioController(engine).use { audio ->
                val player = PlayerState(repository = repo, audio = audio)
                player.adjustVolume(0f)
                player.signedIn(name)
                val scene = appScene(player)
                fun save(page: String) {
                    val settled = System.nanoTime() + 800_000_000L
                    scene.awaitFrame { System.nanoTime() >= settled }
                    check(ImageIO.write(scene.capture(), "png", File(output, "$page.png")))
                }
                fun hasTag(tag: String) =
                    scene.findNode { node ->
                        node.config.getOrNull(SemanticsProperties.TestTag) == tag
                    } != null
                fun awaitArtwork(tag: String, url: String) {
                    val reference = scene.cdnCover(tag, url)
                    scene.awaitFrame { coverError(scene.capture(), scene.artwork(tag), reference) < 16 }
                }
                try {
                    scene.awaitFrame {
                        player.account != null &&
                            player.daily.isNotEmpty() &&
                            player.daily.take(2).all { player.trackPalette(it.sleeve) != null }
                    }
                    save("home")
                    val song =
                        player.daily.first {
                            !it.coverUrl.isNullOrBlank() &&
                                runBlocking { repo.streamInfo(it.id) }.availability ==
                                    Availability.Playable
                        }
                    player.play(song, player.daily, "daily")
                    player.expansionTarget = 1f
                    scene.awaitFrame {
                        player.playing &&
                            player.positionMs > 500 &&
                            hasTag("stage-title") &&
                            !hasTag("paused-record") &&
                            player.sampledPalette != null &&
                            scene.artwork("stage-art").boundsInRoot.width >= 410f
                    }
                    val stageArt = scene.artwork("stage-art")
                    val original = scene.cdnCover("stage-art", checkNotNull(song.coverUrl))
                    val sourceDetail = edgeDetail(original)
                    val bounds = stageArt.boundsInRoot
                    scene.awaitFrame {
                        val frame = scene.capture()
                        val displayed = frame.getSubimage(bounds.left.roundToInt(), bounds.top.roundToInt(),
                            original.width, original.height)
                        coverError(frame, stageArt, original) < 16 &&
                            edgeDetail(displayed) >= .65 * sourceDetail
                    }
                    save("playing")
                    player.togglePlayback()
                    scene.awaitFrame {
                        !player.playing &&
                            hasTag("paused-record") &&
                            scene.artwork("stage-art").boundsInRoot.width <
                                scene.artwork("travel-sleeve").boundsInRoot.width * .83f
                    }
                    save("paused")
                    fun named(label: String) = scene.findNode { node ->
                        label in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
                    }
                    fun click(label: String) {
                        val node = checkNotNull(named(label)) { "找不到 $label" }
                        val action = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(action.config[SemanticsActions.OnClick].action!!.invoke())
                        scene.render(System.nanoTime()).close()
                    }
                    if (named("调节音量") == null) {
                        click("更多播放操作")
                        scene.awaitFrame { named("调节音量") != null }
                    }
                    click("调节音量")
                    scene.awaitFrame { named("播放音量") != null }
                    val stageVolume = checkNotNull(named("播放音量"))
                    assertTrue(stageVolume.config[SemanticsActions.SetProgress].action!!.invoke(.4f))
                    assertEquals(.4f, player.volume)
                    save("player-volume")
                    click("静音")
                    val outsideMenu = scene.artwork("stage-title").boundsInRoot.center
                    scene.sendPointerEvent(PointerEventType.Press, outsideMenu)
                    scene.sendPointerEvent(PointerEventType.Release, outsideMenu)
                    scene.awaitFrame { named("播放音量") == null }
                    click("歌曲评论")
                    scene.awaitFrame { hasTag("comment-row") }
                    save("comments")
                    click("最新")
                    scene.awaitFrame { hasTag("comment-row") }
                    click("关闭")
                    scene.awaitFrame { player.commentsTrack == null }
                    val artistLink = checkNotNull(scene.findNode { it.config.getOrNull(SemanticsActions.OnClick)?.label == "查看歌手主页" })
                    check(artistLink.config[SemanticsActions.OnClick].action!!.invoke())
                    scene.render(System.nanoTime()).close()
                    if (song.artistRefs.size > 1) {
                        scene.awaitFrame { named(song.artistRefs.first().name) != null }
                        click(song.artistRefs.first().name)
                    }
                    scene.awaitFrame { named("播放热门歌曲") != null && !hasTag("stage-title") }
                    val artist = runBlocking { repo.artistTopSongs(song.artistRefs.first().id) }
                    artist.entry.coverUrl?.let { url ->
                        val source = artistPhoto(cdnImage(url))
                        val sizes = mutableMapOf<IntSize, BufferedImage>()
                        scene.awaitFrame {
                            val art = scene.artwork("catalog-portrait")
                            val reference = sizes.getOrPut(art.size) { crop(art.size, source) }
                            coverError(scene.capture(), art, reference) < 18
                        }
                    }
                    save("artist")
                    click("设置")
                    scene.awaitFrame { named("海蓝") != null && named(name) != null }
                    awaitArtwork("account-avatar", checkNotNull(player.account?.avatarUrl))
                    save("settings")
                    click("音乐库")
                    scene.awaitFrame {
                        named("自建与收藏歌单") != null &&
                            player.libraryPlaylists.firstOrNull()?.let { hasTag("playlist-art-${it.id}") } == true
                    }
                    for (list in player.libraryPlaylists.take(4)) {
                        list.coverUrl?.let { awaitArtwork("playlist-art-${list.id}", it) }
                    }
                    save("library")

                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test
    fun accountFmQueuesFreshRecommendationsPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            val batches = mutableListOf<List<TrackSummary>>()
            val recording = object : IeyRepository by repo {
                override suspend fun personalFm() = repo.personalFm().also(batches::add)
            }
            val player = PlayerState(repository = recording)
            player.signedIn(name)
            player.toggleFm()
            val first = batches.single()
            assertTrue(first.isNotEmpty())
            repeat(player.upcoming.size - 1) { player.skip(1) }
            val ending = player.track?.id
            assertTrue(player.nextInQueue.isEmpty())
            player.skip(1)
            player.finishFmStep()
            assertEquals(2, batches.size)
            assertNotEquals(ending, player.track?.id)
            assertTrue(batches.last().any { it.id == player.track?.id })
            assertEquals(player.upcoming.distinctBy(TrackSummary::id), player.upcoming)
        }
    }

    @Test
    fun accountNaturalPlaybackPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            DesktopAudioController().use { audio ->
                val s = PlayerState(repository = repo, audio = audio)
                s.signedIn(owner)
                s.adjustVolume(0f)
                val sync = launch { s.followPlayback(runClock = false) }
                suspend fun await(predicate: () -> Boolean) = withTimeout(65_000) {
                    while (!predicate()) {
                        check(s.playbackError == null) { "Playback failed during continuity test" }
                        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                        delay(40)
                    }
                }
                try {
                    s.toggleFm()
                    val initial = s.upcoming.map { it.id }.toSet()
                    repeat(initial.size.coerceAtMost(8)) {
                        await { s.playing && s.positionMs > 150L }
                        val before = checkNotNull(s.track)
                        val end = s.stream?.trialRange?.endMs ?: before.durationMs
                        s.seekMs((end - 1500).coerceAtLeast(0))
                        await { s.track?.id != before.id && s.playing && s.positionMs > 150L }
                    }
                    assertTrue(s.fmActive)
                    assertTrue(s.upcoming.any { it.id !in initial })
                    val list = s.upcoming.takeLast(2)
                    s.play(list.first(), list, "continuity")
                    await { s.playing && s.stream?.songId == list.first().id && s.positionMs > 150 }
                    s.seekMs(((s.stream?.trialRange?.endMs ?: list.first().durationMs) - 1500).coerceAtLeast(0))
                    await { s.track?.id == list.last().id && s.playing && s.positionMs > 150 }
                } finally { sync.cancelAndJoin() }
            }
        }
    }

    @Test
    fun accountFmPreview() {
        val stored = checkNotNull(desktopLoginStore.read())
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = runBlocking { repo.restoreSession(stored) }
            for (width in listOf(1440, 390)) {
                DesktopAudioController(DesktopAudioEngine()).use { audio ->
                    var reads = 0
                    var signal = byteArrayOf()
                    val meter = object : AudioController by audio {
                        override suspend fun waveform(id: ULong): ByteArray? {
                            reads++
                            return audio.waveform(id)?.also { signal = it }
                        }
                    }
                    val player = PlayerState(repository = repo, audio = meter, darkMode = width == 1440)
                    player.signedIn(name)
                    player.adjustVolume(0f)
                    val scene = appScene(player, width, if (width == 1440) 900 else 844)
                    fun named(label: String) = checkNotNull(scene.findNode {
                        label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    })
                    fun tap(label: String) {
                        val control = named(label)
                        check(control.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    fun waitMs(ms: Long) {
                        val end = System.nanoTime() + ms * 1_000_000L
                        scene.awaitFrame { System.nanoTime() >= end }
                    }
                    fun crop(tag: String): BufferedImage {
                        val b = scene.artwork(tag).boundsInRoot
                        return scene.capture().getSubimage(b.left.roundToInt(), b.top.roundToInt(),
                            b.width.roundToInt(), b.height.roundToInt())
                    }
                    fun buttonColor(label: String): Int {
                        val b = named(label).boundsInRoot
                        return scene.capture().getRGB((b.center.x + b.width * .24f).roundToInt(), b.center.y.roundToInt())
                    }
                    fun waveHash(): Int = crop("fm-waveform").let {
                        it.getRGB(0, 0, it.width, it.height, null, 0, it.width).contentHashCode()
                    }
                    fun save(state: String) {
                        val image = crop("fm-panel")
                        // Empty spots across the panel should be the exact same solid fill.
                        val paper = image.getRGB(image.width / 2, 3)
                        assertEquals(paper, image.getRGB(image.width / 2, image.height - 3))
                        assertEquals(paper, image.getRGB(3, image.height / 2))
                        assertEquals(paper, image.getRGB(image.width - 3, image.height / 2))
                        check(ImageIO.write(image, "png", File(output, "fm-$width-$state.png")))
                    }
                    try {
                        scene.awaitFrame {
                            player.fmTrack?.coverUrl != null &&
                                scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == "fm-cover" } != null
                        }
                        val art = scene.artwork("fm-cover")
                        val expected = scene.cdnCover("fm-cover", player.fmTrack!!.coverUrl!!)
                        scene.awaitFrame { coverError(scene.capture(), art, expected) < 25.0 }
                        waitMs(450)
                        save("ready")
                        val restColor = buttonColor("播放私人 FM")
                        tap("播放私人 FM")
                        scene.awaitFrame { player.playing && player.positionMs > 1800 && signal.size == 64 && signal.any { it != 0.toByte() } }
                        val first = waveHash()
                        scene.awaitFrame { waveHash() != first }
                        save("playing")
                        assertNotEquals(restColor, buttonColor("暂停私人 FM"))
                        if (width == 1440) {
                            val frames = File(output, "fm-motion").apply { mkdirs() }
                            repeat(32) { index ->
                                check(ImageIO.write(crop("fm-panel"), "png", File(frames, "%03d.png".format(index))))
                                waitMs(45)
                            }
                        }
                        tap("暂停私人 FM")
                        scene.awaitFrame { !player.playing }
                        waitMs(550)
                        val frozen = waveHash()
                        val atPause = reads
                        save("paused")
                        waitMs(220)
                        assertEquals(atPause, reads)
                        assertEquals(frozen, waveHash())
                        assertEquals(restColor, buttonColor("播放私人 FM"))
                        if (width == 1440) {
                            val previous = player.fmTrack!!.id
                            tap("下一首 FM")
                            scene.awaitFrame { player.playing && player.fmTrack?.id != previous && player.positionMs > 1600 }
                            save("next")
                            assertNull(runBlocking { audio.waveform(previous) })
                            player.expansionTarget = 1f
                            waitMs(600)
                            val hidden = reads
                            waitMs(220)
                            assertEquals(hidden, reads)
                        }
                    } finally {
                        if (player.playing) {
                            player.togglePlayback()
                            scene.awaitFrame { !player.playing }
                        }
                        scene.close()
                    }
                }
            }
        }
    }

    @Test
    fun accountRankRangesPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            val weekly = checkNotNull(repo.playStats()).ranking
            val all = repo.allTimeRanking()
            assertTrue(weekly.isNotEmpty() && all.size > 10)
            val playable = (10 until minOf(all.size, 30)).first {
                repo.streamInfo(all[it].track.id).availability == Availability.Playable
            }
            val clock = object : ListeningTimeStore by DesktopListeningTime() {
                override fun save(day: kotlinx.datetime.LocalDate, seconds: Long) = Unit
            }
            for (width in listOf(390, 700, 1440)) {
                val audio = DesktopAudioController()
                val s = PlayerState(repository = repo, audio = audio, listeningTime = clock, darkMode = width != 700)
                s.signedIn(name)
                s.adjustVolume(0f)
                s.open("stats")
                val scene = appScene(s, width, 880, ui)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun click(value: String) {
                    val t = checkNotNull(tag(value))
                    check(t.config[SemanticsActions.OnClick].action!!.invoke())
                }
                AutoCloseable { scene.close(); audio.close() }.use {
                    val first = weekly.first()
                    scene.awaitUiFrame { tag("stats-rank-${first.track.id}") != null && tag("rank-period-1") != null }
                    assertEquals(weekly.map { it.track.id to it.plays }, s.weeklyRanking.map { it.track.id to it.plays })
                    assertNull(s.allTimeRanking)
                    click("rank-period-1")
                    scene.awaitUiFrame { s.allTimeRanking != null && tag("stats-rank-${all.first().track.id}") != null }
                    assertEquals(all.map { it.track.id to it.plays }, s.allTimeRanking!!.map { it.track.id to it.plays })
                    val settled = System.nanoTime() + 650_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settled }
                    check(ImageIO.write(scene.capture(), "png", File(output, "stats-all-time-$width.png")))
                    val offset = if (width == 1440) 0 else 2
                    check(scene.artwork("stats-ranking").config[SemanticsActions.ScrollToIndex].action!!.invoke(playable - 1 + offset))
                    val song = all[playable].track
                    val row = "stats-rank-${song.id}"
                    scene.awaitUiFrame { (tag(row)?.boundsInRoot?.height ?: 0f) >= 48f }
                    click(row)
                    scene.awaitUiFrame { s.playing && s.track?.id == song.id && s.queueSource == "stats/all" }
                    assertEquals(all.map { it.track.id }, s.upcoming.map { it.id })
                    s.togglePlayback()
                    scene.awaitUiFrame { !s.playing }
                    click("rank-period-0")
                    scene.awaitUiFrame { tag("stats-rank-${first.track.id}") != null }
                    click("rank-period-1")
                    scene.awaitUiFrame { (tag(row)?.boundsInRoot?.height ?: 0f) >= 48f }
                }
            }
        }
    }

    @Test
    fun accountBrowsePreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            DesktopAudioController(DesktopAudioEngine()).use { audio ->
                val deviceTime = object : ListeningTimeStore by DesktopListeningTime() {
                    override fun save(day: kotlinx.datetime.LocalDate, seconds: Long) = Unit
                }
                val player = PlayerState(repository = repo, audio = audio, listeningTime = deviceTime)
                player.adjustVolume(0f)
                player.signedIn(name)
                for ((width, height) in listOf(1440 to 900, 700 to 850, 390 to 844)) {
                    player.dark = width != 700
                    player.selectTab(Tab.Library)
                    player.expansionTarget = 0f
                    val scene = appScene(player, width, height, ui)
                    fun tagged(tag: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    fun click(node: SemanticsNode) {
                        val control = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(control.config[SemanticsActions.OnClick].action!!.invoke())
                        scene.render(System.nanoTime()).close()
                    }
                    fun label(value: String) = checkNotNull(scene.findNode { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value } ||
                            value in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    })
                    suspend fun save(page: String) {
                        val until = System.nanoTime() + 850_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= until }
                        check(ImageIO.write(scene.capture(), "png", File(output, "$page-$width.png")))
                    }
                    try {
                        scene.awaitUiFrame { player.recent.isNotEmpty() && player.libraryPlaylists.isNotEmpty() &&
                            tagged("library-favorite-play") != null }
                        save("library")
                        click(scene.artwork("library-stats"))
                        scene.awaitUiFrame { tagged("stats-day-0") != null }
                        save("stats-week")
                        val today = player.date.dayOfWeek.ordinal
                        click(scene.artwork("stats-day-$today"))
                        assertTrue(scene.artwork("stats-day-$today").config[SemanticsProperties.Selected])
                        save("stats-day")
                        click(label("本周合计"))
                        assertFalse(scene.artwork("stats-day-$today").config[SemanticsProperties.Selected])
                        player.pop()
                        scene.awaitUiFrame { tagged("library-favorite-play") != null && tagged("stats-day-0") == null }
                        click(scene.artwork("library-favorite-play"))
                        assertEquals("liked", player.queueSource)
                        val recent = player.recent.lastOrNull { tagged("library-recent-${it.id}") != null } ?: error("缺少最近播放")
                        click(scene.artwork("library-recent-${recent.id}"))
                        assertEquals(recent.id, player.track?.id)
                        assertEquals("recent", player.queueSource)
                        player.selectTab(Tab.Discover)
                        scene.awaitUiFrame { player.charts.isNotEmpty() && tagged("chart-tab-${player.charts.first().playlist.id}") != null }
                        if (width < 600) click(label(player.charts[1].playlist.name))
                        val chart = player.charts[if (width < 600) 1 else 0]
                        scene.awaitUiFrame { chart.preview != null && tagged("chart-tab-${chart.playlist.id}") != null }
                        save("discover")
                        if (width == 390 && player.playlists.size >= 3) {
                            val viewport = scene.artwork("page-viewport").boundsInRoot
                            player.playlists.take(2).forEach { list ->
                                val title = scene.artwork("playlist-title-${list.id}")
                                assertTrue(title.positionInRoot.y + title.size.height <= viewport.bottom,
                                    "首屏应显示前两张推荐歌单的标题")
                            }
                            val shelf = scene.artwork("discover-sleeves").boundsInRoot
                            val start = Offset(shelf.right - 14f, shelf.center.y)
                            val end = Offset(shelf.left + 34f, shelf.center.y)
                            fun touch(type: PointerEventType, point: Offset) {
                                scene.sendPointerEvent(type, point, type = PointerType.Touch)
                                scene.render(System.nanoTime()).close()
                            }
                            fun at(point: Offset) = player.playlists.indexOfFirst { list ->
                                tagged("shelf-playlist-${list.id}")?.boundsInRoot?.contains(point) == true
                            }
                            var leading = at(end)
                            assertEquals(0, leading)
                            repeat(2) {
                                touch(PointerEventType.Press, start)
                                for (step in 1..10) touch(PointerEventType.Move, start + (end - start) * (step / 10f))
                                delay(140)
                                touch(PointerEventType.Release, end)
                                val finish = System.nanoTime() + 470_000_000L
                                scene.awaitUiFrame { System.nanoTime() >= finish }
                                val next = at(end)
                                assertTrue(next > leading, "连续滑动后歌单应继续前进")
                                leading = next
                            }
                            save("discover-swiped")
                            touch(PointerEventType.Press, end)
                            touch(PointerEventType.Release, end)
                            scene.awaitUiFrame { player.stack.last().startsWith("list/") }
                            assertEquals("list/${player.playlists[leading].id}", player.stack.last())
                            player.pop()
                            scene.awaitUiFrame { chart.preview != null && tagged("chart-tab-${chart.playlist.id}") != null }
                        }
                        val song = checkNotNull(chart.preview).tracks[1]
                        click(scene.artwork("chart-song-${chart.playlist.id}-${song.id}"))
                        assertEquals(song.id, player.track?.id)
                        assertEquals("playlist/${chart.playlist.id}", player.queueSource)
                        scene.awaitUiFrame { player.upcoming.size > checkNotNull(chart.preview).tracks.size }
                        assertEquals(song.id, player.track?.id)
                        scene.hoverChart(chart.playlist.id)
                        scene.awaitUiFrame { tagged("chart-open-${chart.playlist.id}") != null }
                        click(scene.artwork("chart-open-${chart.playlist.id}"))
                        assertEquals("list/${chart.playlist.id}", player.stack.last())
                        player.expansionTarget = 1f
                        scene.awaitUiFrame { tagged("stage-title") != null }
                        click(label("歌曲评论"))
                        scene.awaitUiFrame { tagged("comment-row") != null }
                        save("comments")
                        val panel = scene.artwork("comments-panel").boundsInRoot
                        if (width >= 600) {
                            if (width >= 1180) {
                                val deck = scene.artwork("player-surface").boundsInRoot
                                assertTrue(deck.right <= panel.left && deck.width >= 800f)
                                assertEquals(426f, panel.width, 1f)
                            } else assertEquals(460f, panel.width, 1f)
                            assertEquals(width - 12f, panel.right, 1f)
                        } else assertTrue(panel.width >= width - 2)
                        click(label("最新"))
                        scene.awaitUiFrame { tagged("comment-row") != null }
                        if (width == 1440) {
                            val outside = Offset(panel.left - 24f, panel.center.y)
                            scene.sendPointerEvent(PointerEventType.Press, outside)
                            scene.sendPointerEvent(PointerEventType.Release, outside)
                            scene.render(System.nanoTime()).close()
                            assertEquals(song.id, player.commentsTrack?.id)
                        }
                        click(label("关闭"))
                        scene.awaitUiFrame { player.commentsTrack == null }
                    } finally {
                        scene.close()
                    }
                }
            }
        }
    }

    @Test
    fun accountSearchPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) }
            val query = "あたらよ"
            val album = runBlocking { repo.searchAlbums(query, 0, 24) }.first { !it.coverUrl.isNullOrBlank() }
            DesktopAudioController(DesktopAudioEngine()).use { audio ->
                for ((width, height) in listOf(390 to 844, 700 to 850, 1440 to 900)) {
                    val s = PlayerState(darkMode = width != 700, repository = repo, audio = audio)
                    s.adjustVolume(0f)
                    s.signedIn(name)
                    val scene = appScene(s, width, height)
                    fun label(value: String) = scene.findNode {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { item -> item.text == value }
                    }
                    fun byTag(tag: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    fun input() = scene.findNode { SemanticsActions.SetText in it.config }
                    fun click(node: SemanticsNode?) {
                        val control = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(control.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    AutoCloseable { scene.close() }.use {
                        scene.awaitFrame { byTag("search-pill") != null && s.recent.isNotEmpty() }
                        click(byTag("search-pill"))
                        scene.awaitFrame { byTag("search-results") != null && input() != null }
                        click(label("专辑"))
                        val field = checkNotNull(input())
                        check(field.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString(query)))
                        val tag = "release-art-${album.id}"
                        scene.awaitFrame { byTag(tag) != null }
                        val image = scene.cdnCover(tag, checkNotNull(album.coverUrl))
                        scene.awaitFrame { coverError(scene.capture(), scene.artwork(tag), image) < 20 }
                        check(ImageIO.write(scene.capture(), "png", File(output, "search-albums-$width.png")))
                        assertTrue(s.searchHistory.terms.isEmpty())
                        click(byTag(tag))
                        scene.awaitFrame { s.stack.last() == "album/${album.id}" }
                        assertEquals(listOf(query), s.searchHistory.terms)
                        s.pop()
                        scene.awaitFrame { byTag(tag) != null }
                        assertEquals(query, s.query)
                        val clear = scene.findNode { "清除搜索词" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                        click(clear)
                        scene.awaitFrame { label("最近搜索") != null }
                        assertTrue(s.query.isEmpty())
                        val recentAlbums = s.recent.filter { it.albumId != null && it.album.isNotBlank() && !it.coverUrl.isNullOrBlank() }
                            .distinctBy { it.albumId }.take(if (width < 600) 2 else 3)
                        for (track in recentAlbums) {
                            val art = "release-art-${track.albumId}"
                            scene.awaitFrame { byTag(art)?.boundsInRoot?.height?.let { it >= 48f } == true }
                            val source = scene.cdnCover(art, checkNotNull(track.coverUrl))
                            scene.awaitFrame { coverError(scene.capture(), scene.artwork(art), source) < 20 }
                        }
                        check(ImageIO.write(scene.capture(), "png", File(output, "search-recent-$width.png")))
                    }
                }
            }
        }
    }

    @Test
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    fun accountCommentThreadPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val nickname = runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) }
            val song = runBlocking { repo.searchTracks("海阔天空 Beyond", 0, 50) }.first { it.id == 347230uL }
            val hot = runBlocking { repo.comments(song.id, false, 1, "0") }
            val index = hot.comments.indices.first { it > 0 && hot.comments[it].replyCount > 20 }
            val parent = hot.comments[index]
            val first = runBlocking { repo.commentReplies(song.id, parent.id, null) }
            val next = runBlocking { repo.commentReplies(song.id, parent.id, checkNotNull(first.cursor).toLong()) }
            val addition = next.comments.first { row -> first.comments.none { it.id == row.id } }
            for ((width, height) in listOf(390 to 844, 1440 to 900)) {
                val s = PlayerState(repository = repo, darkMode = width == 390, expanded = 1f)
                s.signedIn(nickname)
                s.play(song, listOf(song), "search/海阔天空")
                s.syncPlayback(0, false)
                val scene = appScene(s, width, height)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun label(value: String) = scene.findNode {
                    value in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { line -> line.text == value }
                }
                fun click(node: SemanticsNode?) {
                    val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(target.config[SemanticsActions.OnClick].action!!.invoke())
                }
                fun jump(tag: String, index: Int) = check(scene.artwork(tag).config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                AutoCloseable { scene.close() }.use {
                    scene.awaitFrame { label("歌曲评论") != null }
                    click(label("歌曲评论"))
                    scene.awaitFrame { tag("comments-panel") != null }
                    scene.awaitFrame { tag("comment-content-${hot.comments.first().id}") != null }
                    val firstFrame = System.nanoTime() + 550_000_000L
                    scene.awaitFrame { System.nanoTime() >= firstFrame }
                    if (width >= 1180) {
                        val reader = scene.artwork("comments-panel").boundsInRoot
                        val stage = scene.artwork("player-surface").boundsInRoot
                        assertEquals(width.toFloat(), stage.width, 1f)
                        assertTrue(reader.left > stage.left && reader.left < stage.right)

                    }
                    check(ImageIO.write(scene.capture(), "png", File(output, "comment-list-$width.png")))
                    jump("comments-list", index)
                    val entry = "open-replies-${parent.id}"
                    scene.awaitFrame { tag(entry) != null }
                    val before = scene.artwork(entry).boundsInRoot.top
                    click(tag(entry))
                    scene.awaitFrame { tag("replies-list") != null && tag("comment-content-${first.comments.first().id}") != null }
                    val settled = System.nanoTime() + 450_000_000L
                    scene.awaitFrame { System.nanoTime() >= settled }
                    check(ImageIO.write(scene.capture(), "png", File(output, "comment-thread-$width.png")))
                    jump("replies-list", first.comments.size + 1)
                    scene.awaitFrame { label("加载更多回复") != null }
                    click(label("加载更多回复"))
                    scene.awaitFrame { tag("comment-content-${addition.id}") != null }
                    if (width < 600) click(label("返回评论列表"))
                    else {
                        scene.sendKeyEvent(androidx.compose.ui.input.key.KeyEvent(androidx.compose.ui.input.key.Key.Escape,
                            androidx.compose.ui.input.key.KeyEventType.KeyDown))
                        scene.sendKeyEvent(androidx.compose.ui.input.key.KeyEvent(androidx.compose.ui.input.key.Key.Escape,
                            androidx.compose.ui.input.key.KeyEventType.KeyUp))
                    }
                    scene.awaitFrame { tag(entry) != null && tag("replies-list") == null }
                    assertEquals(before, scene.artwork(entry).boundsInRoot.top, 2f, "从回复返回应保留主评论位置")
                    click(label("最新"))
                    scene.awaitFrame { tag("comment-row") != null && tag(entry) == null }
                    click(label("关闭"))
                    scene.awaitFrame { s.commentsTrack == null }
                }
            }
        }
    }

    @Test
    fun accountPlaylistDetailPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) }
            val chart = runBlocking { repo.toplists() }.first().playlist
            val first = runBlocking { repo.playlistDetail(chart.id, 0, 50) }
            assertEquals(first.totalTracks, assertNotNull(first.trackIds).size)
            assertTrue(!first.creatorName.isNullOrBlank() && !first.description.isNullOrBlank())
            val next = runBlocking { repo.playlistDetail(chart.id, 50, 50) }
            val row = next.tracks.first()
            DesktopAudioController().use { audio ->
                for ((width, height) in listOf(390 to 844, 700 to 850, 1440 to 900)) {
                    val s = PlayerState(root = Tab.Discover, repository = repo, audio = audio, darkMode = width != 700)
                    s.signedIn(name)
                    s.adjustVolume(0f)
                    val scene = appScene(s, width, height)
                    fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                    fun action(value: String) = scene.findNode { value in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                    fun click(node: SemanticsNode?) {
                        val button = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(button.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    fun jump(index: Int) = check(scene.artwork("playlist-scroll").config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                    AutoCloseable { scene.close() }.use {
                        scene.awaitFrame { tag("chart-tab-${chart.id}") != null }
                        scene.hoverChart(chart.id)
                        scene.awaitFrame { tag("chart-open-${chart.id}") != null }
                        click(tag("chart-open-${chart.id}"))
                        scene.awaitFrame { tag("playlist-description") != null && tag("track-row-${first.tracks.first().id}") != null }
                        assertNotNull(tag("save-playlist"))
                        val cover = scene.cdnCover("playlist-cover", checkNotNull(first.coverUrl))
                        scene.awaitFrame { coverError(scene.capture(), scene.artwork("playlist-cover"), cover) < 18 }
                        check(ImageIO.write(scene.capture(), "png", File(output, "playlist-detail-$width.png")))
                        jump(49)
                        scene.awaitFrame { tag("track-row-${row.id}") != null }
                        click(tag("track-row-${row.id}"))
                        scene.awaitFrame { s.queueSource == "playlist/${chart.id}" && s.track?.id == row.id && s.upcoming.size == first.totalTracks }
                        jump(0)
                        scene.awaitFrame { action("暂停歌单") != null && s.playing }
                        click(action("暂停歌单"))
                        scene.awaitFrame { !s.playing }
                        jump(36)
                        scene.awaitFrame { tag("playlist-cover") == null && (action("返回")?.boundsInRoot?.width ?: 0f) >= 48f }
                        val settled = System.nanoTime() + 650_000_000L
                        scene.awaitFrame { System.nanoTime() >= settled }
                        check(ImageIO.write(scene.capture(), "png", File(output, "playlist-scrolled-$width.png")))
                        click(action("返回"))
                        scene.awaitFrame { s.stack.last() == Tab.Discover.name && tag("chart-tab-${chart.id}") != null }
                    }
                }
            }
        }
    }

    @Test
    fun accountLandscapePlayerPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = repo.restoreSession(checkNotNull(withContext(Dispatchers.IO) { desktopLoginStore.read() }))
            for ((width, height) in listOf(720 to 360, 880 to 400, 1180 to 625)) {
                DesktopAudioController().use { audio ->
                    val s = PlayerState(repository = repo, audio = audio)
                    s.signedIn(name)
                    s.adjustVolume(0f)
                    val scene = appScene(s, width, height, ui)
                    fun named(label: String) = scene.findNode { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                    fun tap(label: String) {
                        val node = checkNotNull(named(label)) { label }
                        val target = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(target.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    suspend fun capture(view: String) {
                        val settle = System.nanoTime() + 600_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= settle }
                        check(ImageIO.write(scene.capture(), "png", File(output, "landscape-$width-$view.png")))
                    }
                    AutoCloseable { scene.close() }.use {
                        scene.awaitUiFrame { s.daily.isNotEmpty() }
                        val song = run {
                            s.daily.first { !it.coverUrl.isNullOrBlank() && repo.streamInfo(it.id).availability == Availability.Playable }
                        }
                        s.play(song, s.daily)
                        s.expansionTarget = 1f
                        scene.awaitUiFrame { s.playing && s.sampledPalette != null && named("歌曲评论") != null }
                        capture("playing")
                        if (height <= 540) {
                            val art = scene.artwork("stage-art").boundsInRoot
                            val title = scene.artwork("stage-title").boundsInRoot
                            assertTrue(art.width >= 220f && art.right < title.left, "封面 $art 与歌曲 $title")
                            for (label in listOf("上一首", "暂停", "下一首", "切换歌词", "待播队列")) {
                                val bounds = checkNotNull(named(label)).boundsInRoot
                                assertTrue(bounds.width >= 47f && bounds.height >= 47f && bounds.bottom <= height - 8f,
                                    "$label 的操作范围 $bounds")
                            }
                        }
                        tap("暂停")
                        scene.awaitUiFrame { !s.playing }
                        capture("paused")
                        tap("切换歌词")
                        scene.awaitUiFrame { s.lyrics && s.verses != null && named("返回封面") != null }
                        capture("lyrics")
                        tap("返回封面")
                        tap("待播队列")
                        scene.awaitUiFrame { s.queue }
                    }
                }
            }
        }
    }

    @Test
    fun accountTimedLyricsPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = repo.restoreSession(checkNotNull(withContext(Dispatchers.IO) { desktopLoginStore.read() }))
            val (song, index, word) = run {
                repo.searchTracks("あたらよ", limit = 12).firstNotNullOf { song ->
                    if (repo.streamInfo(song.id).availability != Availability.Playable) return@firstNotNullOf null
                    val lines = repo.lyrics(song.id).lines
                    (2 until lines.lastIndex).firstNotNullOfOrNull { index ->
                        val line = lines[index]
                        if (line.words.joinToString("") { it.text } != line.text) return@firstNotNullOfOrNull null
                        val middle = line.startMs + (lines[index + 1].startMs - line.startMs) / 2
                        line.words.dropLast(1).filter { it.text.isNotBlank() && it.durationMs >= 350L &&
                            it.startMs + it.durationMs <= lines[index + 1].startMs }
                            .minByOrNull { abs(it.startMs - middle) }?.let { Triple(song, index, it) }
                    }
                }
            }
            for ((width, height) in listOf(390 to 844, 700 to 850, 1440 to 900)) {
                DesktopAudioController().use { audio ->
                    val s = PlayerState(repository = repo, audio = audio, darkMode = width != 700)
                    s.signedIn(name)
                    s.adjustVolume(0f)
                    val scene = appScene(s, width, height, ui)
                    fun tag(label: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == label }
                    AutoCloseable { scene.close() }.use {
                        scene.awaitUiFrame { s.daily.isNotEmpty() }
                        s.play(song, listOf(song))
                        s.expansionTarget = 1f
                        scene.awaitUiFrame { s.playing && s.verses != null && tag("stage-title") != null }
                        s.togglePlayback()
                        scene.awaitUiFrame { !s.playing }
                        if (width < 780) {
                            val toggle = checkNotNull(scene.findNode {
                                "切换歌词" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                            })
                            val button = generateSequence(toggle) { it.parent }.first { SemanticsActions.OnClick in it.config }
                            check(button.config[SemanticsActions.OnClick].action!!.invoke())
                        }
                        var firstFrame: BufferedImage? = null
                        for ((phase, fraction) in listOf("begin" to .04, "end" to .96, "middle" to .50)) {
                            val time = word.startMs + (fraction * word.durationMs).toLong()
                            s.seekMs(time)
                            scene.awaitUiFrame { !s.playing && abs(s.positionMs - time) < 100 &&
                                tag("lyric-line-$index")?.config?.getOrNull(SemanticsProperties.Selected) == true }
                            val settle = System.nanoTime() + 750_000_000L
                            scene.awaitUiFrame { System.nanoTime() >= settle }
                            val text = checkNotNull(tag("lyric-text-$index")).boundsInRoot
                            val frame = scene.capture()
                            firstFrame?.let { first ->
                                val changed = (text.top.toInt() until text.bottom.toInt()).sumOf { y ->
                                    (text.left.toInt() until text.right.toInt()).count { x ->
                                        abs((frame.getRGB(x, y) and 255) - (first.getRGB(x, y) and 255)) > 12 ||
                                            abs((frame.getRGB(x, y) shr 16 and 255) - (first.getRGB(x, y) shr 16 and 255)) > 12
                                    }
                                }
                                assertTrue(changed >= 4, "拖动后当前歌词应有可见的逐字变化，实际 $changed 像素")
                            } ?: run { firstFrame = frame }
                            check(ImageIO.write(frame, "png", File(output, "lyrics-timing-$width-$phase.png")))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun accountAlbumPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) }
            val album = runBlocking {
                val artist = repo.searchArtists("あたらよ").first { it.name == "あたらよ" }
                repo.artistAlbums(artist.id, 0, 80).first { (it.trackCount ?: 0) >= 7 && !it.coverUrl.isNullOrBlank() }
            }
            val record = runBlocking { repo.albumDetail(album.id) }
            assertEquals(album.publishedMs, assertNotNull(record.entry.publishedMs))
            val artist = record.artistRefs.first()
            DesktopAudioController(DesktopAudioEngine()).use { audio ->
                for ((width, height) in listOf(390 to 844, 700 to 850, 1440 to 900)) {
                    val s = PlayerState(root = Tab.Search, darkMode = width != 700, repository = repo, audio = audio)
                    s.adjustVolume(0f)
                    s.signedIn(name)
                    s.query = album.name
                    s.facet = 3
                    val scene = appScene(s, width, height)
                    fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                    fun text(value: String) = scene.findNode {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { line -> line.text == value }
                    }
                    fun click(node: SemanticsNode?) {
                        val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(target.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    AutoCloseable { scene.close() }.use {
                        val tile = "release-art-${album.id}"
                        scene.awaitFrame { tag(tile) != null }
                        click(tag(tile))
                        scene.awaitFrame { scene.findNode { "播放专辑" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } != null && tag("album-cover") != null && tag(tile) == null }
                        val cover = scene.artwork("album-cover")
                        val source = scene.cdnCover("album-cover", checkNotNull(record.entry.coverUrl))
                        scene.awaitFrame { coverError(scene.capture(), cover, source) < 18.0 }
                        assertEquals(cover.size.width, cover.size.height)
                        assertTrue(cover.boundsInRoot.right < scene.artwork("album-title").boundsInRoot.left)
                        val settled = System.nanoTime() + 300_000_000L
                        scene.awaitFrame { System.nanoTime() >= settled }
                        check(ImageIO.write(scene.capture(), "png", File(output, "album-$width.png")))
                        click(scene.findNode { "播放专辑" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                        scene.awaitFrame { s.track?.id == record.tracks.first().id && s.playing && text("暂停") != null }
                        assertEquals(record.tracks.map { it.id }, s.upcoming.map { it.id })
                        click(text("暂停"))
                        scene.awaitFrame { !s.playing }
                        click(text(artist.name))
                        scene.awaitFrame { s.stack.last() == "artist/${artist.id}" && tag("catalog-portrait") != null }
                        s.pop()
                        scene.awaitFrame { tag("album-cover") != null && text("继续播放") != null }
                        check(scene.artwork("album-scroll").config[SemanticsActions.ScrollToIndex].action!!.invoke(record.tracks.size + 1))
                        scene.awaitFrame { tag("album-track-${record.tracks.last().id}") != null }
                        click(tag("album-track-${record.tracks.last().id}"))
                        scene.awaitFrame { s.track?.id == record.tracks.last().id }
                        s.pop()
                        scene.awaitFrame { s.stack.last() == Tab.Search.name && tag(tile) != null }
                    }
                }
            }
        }
    }

    @Test
    fun accountCollectionsPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val nickname = runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) }
            val cutoff = System.currentTimeMillis() + 86_400_000L
            assertTrue(runBlocking { repo.recentHistory() }.any { (it.playedAtMs ?: 0L) in 946_684_800_000L..cutoff },
                "真实最近播放应包含毫秒播放日期")
            DesktopAudioController(DesktopAudioEngine()).use { audio ->
                for ((width, height) in listOf(390 to 844, 700 to 850, 1440 to 900)) {
                    val s = PlayerState(root = Tab.Profile, repository = repo, audio = audio, darkMode = width != 700)
                    s.adjustVolume(0f)
                    s.signedIn(nickname)
                    val scene = appScene(s, width, height)
                    fun byLabel(text: String) = scene.findNode {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { value -> value.text == text }
                    }
                    fun byTag(tag: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    fun action(node: SemanticsNode?) {
                        val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(target.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    fun search(text: String) {
                        val field = scene.findNode { SemanticsActions.SetText in it.config &&
                            it.config.getOrNull(SemanticsProperties.TestTag) == "collection-filter" }
                        check(checkNotNull(field).config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString(text)))
                    }
                    AutoCloseable { scene.close() }.use {
                        scene.awaitFrame { s.favorites.size >= 5 && s.recent.size >= 5 && byTag("listener-likes") != null }
                        for (liked in listOf(true, false)) {
                            val route = if (liked) "liked" else "recent"
                            action(byTag(if (liked) "listener-likes" else "listener-recent"))
                            val tracks = if (liked) s.favorites.toList() else s.recent
                            scene.awaitFrame { byTag("collection-list") != null && byTag("track-row-${tracks.first().id}") != null }
                            if (!liked) scene.awaitFrame { byTag("history-day") != null }
                            val settled = System.nanoTime() + 550_000_000L
                            scene.awaitFrame { System.nanoTime() >= settled }
                            check(ImageIO.write(scene.capture(), "png", File(output, "collection-$route-$width.png")))
                            val list = checkNotNull(byTag("collection-list"))
                            check(list.config[SemanticsActions.ScrollToIndex].action!!.invoke(tracks.lastIndex))
                            scene.awaitFrame { byTag("track-row-${tracks.last().id}") != null }
                            action(scene.findNode { (if (liked) "收藏顺序" else "最近优先") in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                            scene.awaitFrame { byLabel("按歌手") != null }
                            action(byLabel("按歌手"))
                            scene.awaitFrame { byTag("track-row-${tracks.sortedBy { it.artist.lowercase() }.first().id}") != null }
                            action(scene.findNode { "在列表中查找" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                            scene.awaitFrame { byTag("collection-filter") != null }
                            search("IEY-QA-no-matching-tracks")
                            scene.awaitFrame { byLabel("没有匹配的曲目") != null }
                            action(scene.findNode { "清除搜索词" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                            val song = tracks[2]
                            search(song.name)
                            scene.awaitFrame { byTag("track-row-${song.id}") != null }
                            action(byTag("track-row-${song.id}"))
                            scene.awaitFrame { s.track?.id == song.id && s.queueSource?.startsWith(route) == true }
                            assertTrue(s.upcoming.all { it.name.contains(song.name, true) || it.artist.contains(song.name, true) || it.album.contains(song.name, true) })
                            s.pop()
                            scene.awaitFrame { byTag("listener-stats") != null }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun accountQueuePreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val account = checkNotNull(restoreDesktopSession(repo))
            DesktopAudioController(DesktopAudioEngine()).use { audio ->
                for ((width, height) in listOf(1440 to 900, 390 to 844)) {
                    val player = PlayerState(repository = repo, audio = audio)
                    player.adjustVolume(0f)
                    player.signedIn(account)
                    val scene = appScene(player, width, height, ui)
                    fun byTag(tag: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    fun byDescription(text: String) = scene.findNode { text in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                    fun byText(text: String) = scene.findNode {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { item -> item.text == text }
                    }
                    fun click(node: SemanticsNode) {
                        val action = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(action.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    try {
                        scene.awaitUiFrame { player.daily.size >= 5 && player.track != null && byTag("dock-title") != null }
                        if (width < 600) {
                            val title = scene.artwork("dock-title").boundsInRoot
                            val point = Offset(title.center.x, title.top + 3f)
                            scene.sendPointerEvent(PointerEventType.Press, point)
                            scene.sendPointerEvent(PointerEventType.Release, point)
                        }
                        scene.awaitUiFrame { byDescription("待播队列") != null }
                        click(checkNotNull(byDescription("待播队列")))
                        val current = player.track!!.id
                        val third = player.nextInQueue[2]
                        scene.awaitUiFrame { byDescription("编辑待播队列") != null }
                        click(checkNotNull(byDescription("编辑待播队列")))
                        scene.awaitUiFrame { byDescription("${third.name}的队列操作") != null }
                        click(checkNotNull(byDescription("${third.name}的队列操作")))
                        scene.awaitUiFrame { byText("下一首播放") != null }
                        click(checkNotNull(byText("下一首播放")))
                        scene.awaitUiFrame {
                            val i = player.upcoming.indexOfFirst { it.id == current }
                            player.upcoming[(i + 1) % player.upcoming.size].id == third.id
                        }
                        val dragged = player.nextInQueue[3]
                        val target = player.nextInQueue[1]
                        val type = if (width < 600) PointerType.Touch else PointerType.Mouse
                        suspend fun reorderGesture(to: Offset, hold: suspend () -> Unit = {}) {
                            val from = scene.artwork("queue-handle-${dragged.id}").boundsInRoot.center
                            scene.sendPointerEvent(PointerEventType.Move, from, type = type)
                            scene.sendPointerEvent(PointerEventType.Press, from, type = type)
                            for (step in 1..14) {
                                val position = from + (to - from) * (step / 14f)
                                scene.sendPointerEvent(PointerEventType.Move, position, type = type)
                                scene.render(System.nanoTime()).close()
                                delay(18)
                            }
                            hold()
                            scene.sendPointerEvent(PointerEventType.Release, to, type = type)
                        }
                        val rowSettle = System.nanoTime() + 500_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= rowSettle }
                        reorderGesture(scene.artwork("queue-handle-${target.id}").boundsInRoot.center)
                        scene.awaitUiFrame { player.nextInQueue[1].id == dragged.id }
                        val boundary = scene.artwork("queue-list").boundsInRoot
                        val nearBottom = Offset(scene.artwork("queue-handle-${dragged.id}").boundsInRoot.center.x, boundary.bottom - 7f)
                        val beyond = if (width < 600) 8 else 12
                        if (player.nextInQueue.size > beyond + 1) {
                            reorderGesture(nearBottom) {
                                scene.awaitUiFrame { player.nextInQueue.indexOfFirst { it.id == dragged.id } >= beyond }
                                check(ImageIO.write(scene.capture(), "png", File(output, "queue-drag-$width.png")))
                            }
                        }
                        assertEquals(false, player.playing)
                        assertEquals(current, player.track?.id)
                        click(checkNotNull(byText("完成")))
                        click(checkNotNull(byTag("queue-mode")))
                        scene.awaitUiFrame { byTag("mode-Shuffle") != null }
                        val menuSettled = System.nanoTime() + 350_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= menuSettled }
                        check(ImageIO.write(scene.capture(), "png", File(output, "queue-modes-$width.png")))
                        click(checkNotNull(byTag("mode-Shuffle")))
                        scene.awaitUiFrame { player.playbackMode == PlaybackMode.Shuffle && byTag("mode-Shuffle") == null }
                        assertEquals(current, player.track?.id)
                        assertEquals(player.daily.map { it.id }.toSet(), player.upcoming.map { it.id }.toSet())
                        click(checkNotNull(byTag("queue-mode")))
                        scene.awaitUiFrame { byTag("mode-ListLoop") != null }
                        click(checkNotNull(byTag("mode-ListLoop")))
                        scene.awaitUiFrame { player.playbackMode == PlaybackMode.ListLoop }
                        assertEquals(third, player.nextInQueue.first())
                        val settled = System.nanoTime() + 800_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= settled }
                        check(ImageIO.write(scene.capture(), "png", File(output, "queue-$width.png")))
                        val queueList = scene.artwork("queue-list")
                        check(queueList.config[SemanticsActions.ScrollToIndex].action!!.invoke(0))
                        val remove = player.nextInQueue[1]
                        scene.awaitUiFrame { byTag("queued-${remove.id}")?.boundsInRoot?.height?.let { it > 45f } == true }
                        val row = checkNotNull(byTag("queued-${remove.id}")).boundsInRoot
                        val start = Offset(row.right - 16f, row.center.y)
                        scene.sendPointerEvent(PointerEventType.Move, start, type = type)
                        scene.sendPointerEvent(PointerEventType.Press, start, type = type)
                        for (step in 1..12) {
                            scene.sendPointerEvent(PointerEventType.Move, start - Offset(row.width * .8f * step / 12, 0f), type = type)
                            scene.render(System.nanoTime()).close()
                            delay(18)
                        }
                        scene.sendPointerEvent(PointerEventType.Release, start - Offset(row.width * .8f, 0f), type = type)
                        scene.awaitUiFrame { player.nextInQueue.none { it.id == remove.id } }
                        assertEquals(current, player.track?.id)
                        if (width < 600) {
                            val start = checkNotNull(byTag("queue-heading")).boundsInRoot.center
                            scene.sendPointerEvent(PointerEventType.Press, start)
                            for (step in 1..10) {
                                scene.sendPointerEvent(PointerEventType.Move, start + Offset(0f, step * 15f))
                                scene.render(System.nanoTime()).close()
                            }
                            scene.sendPointerEvent(PointerEventType.Release, start + Offset(0f, 150f))
                        } else click(checkNotNull(byDescription("关闭队列")))
                        scene.awaitUiFrame { byTag("queue-panel") == null }
                    } finally { scene.close() }
                }
            }
        }
    }

    @Test
    fun accountSearchSongBrowsingPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            val s = PlayerState(repository = repo, root = Tab.Search)
            s.signedIn(name)
            s.query = "あたらよ"
            val scene = appScene(s, 1440, 900, ui)
            fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
            fun scroll(index: Int) = check(scene.artwork("search-results").config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
            fun press(tag: String) {
                val center = scene.artwork(tag).boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, center, type = PointerType.Mouse,
                    buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true))
                scene.sendPointerEvent(PointerEventType.Release, center, type = PointerType.Mouse)
            }
            AutoCloseable { scene.close() }.use {
                scene.awaitUiFrame { s.search.songs.items.size >= 24 && s.daily.isNotEmpty() }
                val first = s.search.songs.items.first()
                scene.awaitUiFrame { tag("search-album-${first.id}") != null && s.trackPalette(first.sleeve) != null }
                val current = s.track?.id
                scene.sendPointerEvent(PointerEventType.Move, scene.artwork("track-row-${first.id}").boundsInRoot.centerLeft + Offset(75f, 0f),
                    type = PointerType.Mouse)
                val settled = System.nanoTime() + 400_000_000L
                scene.awaitUiFrame { tag("track-preview-${first.id}") != null && System.nanoTime() >= settled }
                check(ImageIO.write(scene.capture(), "png", File(output, "search-songs-1440.png")))
                assertNull(tag("track-row-${s.search.songs.items[20].id}"))
                scroll(23)
                scene.awaitUiFrame { s.search.songs.items.size > 28 }
                val index = (25 until s.search.songs.items.size).first {
                    val song = s.search.songs.items[it]
                    song.artistRefs.size == 1 && song.albumId != null
                }
                val song = s.search.songs.items[index]
                val row = "track-row-${song.id}"
                scroll(index)
                scene.awaitUiFrame { tag("search-album-${song.id}")?.boundsInRoot?.height?.let { it >= 45f } == true }
                val top = checkNotNull(tag(row)).boundsInRoot.top
                press("search-album-${song.id}")
                scene.awaitUiFrame { s.stack.last() == "album/${song.albumId}" && tag("album-cover") != null }
                assertEquals(current, s.track?.id)
                assertEquals(listOf(s.query), s.searchHistory.terms)
                s.pop()
                scene.awaitUiFrame { tag("album-cover") == null && tag(row)?.boundsInRoot?.top?.let { kotlin.math.abs(it - top) < 2f } == true }
                press("search-artist-${song.id}")
                scene.awaitUiFrame { s.stack.last() == "artist/${song.artistRefs.single().id}" && tag("catalog-portrait") != null }
                assertEquals(current, s.track?.id)
            }
        }
    }

    @Test
    fun accountCatalogResultsNavigationPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val nickname = checkNotNull(restoreDesktopSession(repo))
            for (width in listOf(390, 1280)) {
                val audio = DesktopAudioController()
                val s = PlayerState(repository = repo, audio = audio, root = Tab.Search, darkMode = width == 390)
                s.signedIn(nickname)
                s.adjustVolume(0f)
                s.query = "夜"
                s.facet = 2
                val scene = appScene(s, width, 850, ui)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun click(node: SemanticsNode) {
                    val link = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(link.config[SemanticsActions.OnClick].action!!.invoke())
                }
                fun scroll(to: Int) = check(scene.artwork("search-results").config[SemanticsActions.ScrollToIndex].action!!.invoke(to))
                AutoCloseable { scene.close(); audio.close() }.use {
                    scene.awaitUiFrame { s.search.artists.items.size >= 24 }
                    val lead = assertNotNull(s.search.exactArtist)
                    assertEquals(s.query, lead.name.trim())
                    scene.awaitUiFrame { (tag("search-artist-result-${lead.id}")?.boundsInRoot?.height ?: 0f) > 100f &&
                        tag("matched-artist-songs") != null }
                    val settle = System.nanoTime() + 700_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settle }
                    check(ImageIO.write(scene.capture(), "png", File(output, "search-artists-$width.png")))
                    scroll(23)
                    scene.awaitUiFrame { s.search.artists.items.size > 26 }
                    val artist = s.search.artists.items[25]
                    scroll(25)
                    val key = "search-artist-result-${artist.id}"
                    scene.awaitUiFrame { (tag(key)?.boundsInRoot?.height ?: 0f) >= 48f }
                    val top = scene.artwork(key).boundsInRoot.top
                    s.facet = 1
                    scene.awaitUiFrame { s.search.playlists.items.size >= 24 }
                    val first = s.search.playlists.items.first()
                    scene.awaitUiFrame { (tag("search-playlist-result-${first.id}")?.boundsInRoot?.height ?: 0f) >= 64f }
                    val preview = "preview-playlist-${first.id}"
                    click(scene.artwork(preview))
                    scene.awaitUiFrame { s.search.playlistSamples[first.id]?.isNotEmpty() == true }
                    val sample = s.search.playlistSamples.getValue(first.id).first()
                    scene.awaitUiFrame { (tag("playlist-sample-${sample.id}")?.boundsInRoot?.height ?: 0f) >= 48f }
                    val settled = System.nanoTime() + 500_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settled }
                    check(ImageIO.write(scene.capture(), "png", File(output, "search-playlists-$width.png")))
                    val neighbor = s.search.playlists.items[1]
                    val secondPreview = "preview-playlist-${neighbor.id}"
                    click(scene.artwork(secondPreview))
                    scene.awaitUiFrame { s.search.playlistSamples[neighbor.id]?.isNotEmpty() == true &&
                        tag("playlist-sample-${sample.id}") != null }
                    click(scene.artwork(secondPreview))
                    click(scene.artwork("playlist-sample-${sample.id}"))
                    scene.awaitUiFrame { s.track?.id == sample.id && s.queueSource == "playlist/${first.id}" && s.playing }
                    click(scene.artwork("playlist-sample-${sample.id}"))
                    scene.awaitUiFrame { !s.playing }
                    click(scene.artwork(preview))
                    scene.awaitUiFrame { tag("playlist-sample-${sample.id}") == null }
                    scroll(23)
                    scene.awaitUiFrame { s.search.playlists.items.size > 26 }
                    val playlist = s.search.playlists.items[25]
                    scroll(25)
                    val playlistKey = "search-playlist-result-${playlist.id}"
                    scene.awaitUiFrame { (tag(playlistKey)?.boundsInRoot?.height ?: 0f) >= 64f }
                    click(scene.artwork(playlistKey))
                    scene.awaitUiFrame { s.stack.last() == "list/${playlist.id}" && tag(playlistKey) == null }
                    s.pop()
                    scene.awaitUiFrame { (tag(playlistKey)?.boundsInRoot?.height ?: 0f) >= 64f }
                    s.facet = 2
                    scene.awaitUiFrame { tag(key)?.boundsInRoot?.top?.let { abs(it - top) < 2f } == true }
                    click(scene.artwork(key))
                    scene.awaitUiFrame { s.stack.last() == "artist/${artist.id}" && tag("catalog-portrait") != null }
                    s.pop()
                    scene.awaitUiFrame { tag(key)?.boundsInRoot?.top?.let { abs(it - top) < 2f } == true }
                }
            }
        }
    }

    @Test
    fun accountTrackActionsPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            val query = "あたらよ"
            val results = repo.searchTracks(query, limit = 8)
            for (width in listOf(390, 700, 1280)) {
                DesktopAudioController().use { audio ->
                    val s = PlayerState(repository = repo, audio = audio, root = Tab.Search, darkMode = width != 700)
                    s.signedIn(name)
                    s.adjustVolume(0f)
                    s.query = query
                    val scene = appScene(s, width, 850, ui)
                    fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                    fun label(value: String) = scene.findNode { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value } ||
                            value in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    }
                    fun tap(node: SemanticsNode?) {
                        val button = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(button.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    AutoCloseable { scene.close() }.use {
                        scene.awaitUiFrame { s.daily.isNotEmpty() && tag("track-row-${results.first().id}") != null }
                        val song = results.first { it.id != s.track?.id && it.albumId != null && it.artistRefs.isNotEmpty() }
                        val active = checkNotNull(s.track)
                        s.play(active, listOf(active))
                        scene.awaitUiFrame { s.playing }
                        s.togglePlayback()
                        scene.awaitUiFrame { !s.playing }
                        val position = s.positionMs
                        suspend fun openMenu(target: TrackSummary = song) {
                            val row = checkNotNull(tag("track-row-${target.id}"))
                            when (width) {
                                390 -> check(row.config[SemanticsActions.OnLongClick].action!!.invoke())
                                700 -> tap(label("${target.name}的更多操作"))
                                else -> {
                                    val point = row.boundsInRoot.center
                                    scene.sendPointerEvent(PointerEventType.Move, point, type = PointerType.Mouse)
                                    scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Mouse,
                                        buttons = androidx.compose.ui.input.pointer.PointerButtons(isSecondaryPressed = true))
                                    scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Mouse,
                                        buttons = androidx.compose.ui.input.pointer.PointerButtons())
                                }
                            }
                            scene.awaitUiFrame { tag("song-actions") != null && label("下一首播放") != null }
                        }
                        openMenu()
                        val settle = System.nanoTime() + 650_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= settle }
                        check(ImageIO.write(scene.capture(), "png", File(output, "song-actions-$width.png")))
                        tap(label("下一首播放"))
                        scene.awaitUiFrame { s.nextInQueue.firstOrNull()?.id == song.id && tag("song-actions") == null }
                        assertFalse(s.playing)
                        assertEquals(active.id, s.track?.id)
                        assertEquals(position, s.positionMs)
                        openMenu()
                        tap(label("查看专辑"))
                        scene.awaitUiFrame { s.stack.last() == "album/${song.albumId}" && tag("album-cover") != null }
                        s.pop()
                        scene.awaitUiFrame { tag("album-cover") == null && tag("track-row-${song.id}") != null }
                        openMenu()
                        tap(label("歌曲评论"))
                        scene.awaitUiFrame { s.commentsTrack?.id == song.id && tag("comments-panel") != null }
                        assertEquals(active.id, s.track?.id)
                        tap(label("关闭"))
                        scene.awaitUiFrame { tag("comments-panel") == null }
                        val other = results.first { it.id != song.id && it.id != active.id }
                        openMenu(other)
                        tap(label("添加到播放队列"))
                        scene.awaitUiFrame {
                            s.nextInQueue.lastOrNull()?.id == other.id &&
                                label("已将《${other.name}》加入队列") != null &&
                                label("下一首播放《${song.name}》") == null && label("查看队列") != null
                        }
                        tap(label("查看队列"))
                        scene.awaitUiFrame { tag("queue-panel") != null && label("编辑待播队列") != null }
                        tap(label("编辑待播队列"))
                        scene.awaitUiFrame { label("${other.name}的队列操作") != null }
                        tap(label("${other.name}的队列操作"))
                        scene.awaitUiFrame { label("从队列移除") != null }
                        tap(label("从队列移除"))
                        scene.awaitUiFrame { s.nextInQueue.size == 1 }
                        assertEquals(song.id, s.nextInQueue.single().id)
                        assertEquals(active.id, s.track?.id)
                        assertEquals(position, s.positionMs)
                    }
                }
            }
        }
    }

    @Test
    fun accountDesktopStartupPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val s = PlayerState(repository = repo)
            val releaseNetwork = CompletableDeferred<Unit>()
            val scene = ImageComposeScene(1280, 850, coroutineContext = ui) {
                val owner = rememberNavigationEventDispatcherOwner(parent = null)
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                    AccountSessionGate(s, false, restore = {
                        releaseNetwork.await()
                        restoreDesktopSession(repo)
                    }, discardInMemory = repo::abandonRestoration) { IeyApp(s, runClock = false) }
                }
            }
            AutoCloseable { scene.close() }.use {
                scene.awaitUiFrame { scene.findNode {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == "先逛逛" }
                } != null }
                check(ImageIO.write(scene.capture(), "png", File(output, "startup-restoring.png")))
                assertNull(s.nickname)
                assertTrue(s.daily.isEmpty())
                releaseNetwork.complete(Unit)
                scene.awaitUiFrame { s.account != null && s.daily.isNotEmpty() && !s.account?.avatarUrl.isNullOrBlank() }
                assertFalse(s.loginVisible)
            }
        }
    }

    @Test
    fun accountSignOutPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        // Restore a real account into a separate core. Its credential store exists only in memory.
        var stored = desktopLoginStore.read()
        var attempts = 0
        RustIeyRepository(IeyCore(), removeSession = {
            if (++attempts == 1) error("test deletion failure")
            stored = null
        }).use { repo ->
            val name = runBlocking { repo.restoreSession(checkNotNull(stored)) }
            DesktopAudioController().use { audio ->
                val s = PlayerState(root = Tab.Profile, repository = repo, audio = audio).apply { open("settings") }
                s.signedIn(name)
                s.query = "海阔天空"
                s.rememberSearch()
                s.adjustVolume(0f)
                val scene = appScene(s, 1280, 850)
                fun label(text: String) = scene.findNode { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
                }
                fun click(text: String) {
                    val item = generateSequence(checkNotNull(label(text))) { it.parent }
                        .first { SemanticsActions.OnClick in it.config }
                    check(item.config[SemanticsActions.OnClick].action!!.invoke())
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitFrame { s.account?.avatarUrl != null && s.userLists.isNotEmpty() && s.favorites.isNotEmpty() && s.daily.isNotEmpty() }
                    click("退出登录")
                    scene.awaitFrame { label("退出登录？") != null }
                    check(ImageIO.write(scene.capture(), "png", File(output, "account-signout-1280.png")))
                    click("取消")
                    scene.awaitFrame { label("退出登录？") == null }
                    assertEquals(0, attempts)
                    click("退出登录")
                    scene.awaitFrame { label("退出") != null }
                    click("退出")
                    scene.awaitFrame { label("重试") != null }
                    assertEquals(name, runBlocking { repo.listener() }?.nickname)
                    assertNotNull(stored)
                    click("重试")
                    scene.awaitFrame { label("尚未登录") != null && s.daily.isNotEmpty() }
                    assertNull(stored)
                    assertNull(runBlocking { repo.listener() })
                    assertNull(s.account)
                    assertFalse(s.playing)
                    assertTrue(s.favorites.isEmpty() && s.userLists.isEmpty() && s.recent.isEmpty())
                    assertEquals("推荐新歌", s.recommendationTitle)
                    assertEquals(listOf("海阔天空"), s.searchHistory.terms)
                    click("登录网易云")
                    scene.awaitFrame { s.loginVisible }
                }
            }
        }
    }

    @Test
    fun accountResumePlaybackPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        val directory = java.nio.file.Files.createTempDirectory("iey-account-resume-").toFile()
        try {
            RustIeyRepository(IeyCore()).use { repo ->
                val name = checkNotNull(restoreDesktopSession(repo))
                var saved: List<TrackSummary> = emptyList()
                var position = 0L
                for (reopen in listOf(false, true)) DesktopAudioController().use { audio ->
                    val player = PlayerState(repository = repo, audio = audio,
                        sessionStore = FilePlaybackSessions(directory.toOkioPath()))
                    player.signedIn(name)
                    player.adjustVolume(0f)
                    val scene = appScene(player, 1280, 850, ui)
                    AutoCloseable { scene.close() }.use {
                        scene.awaitUiFrame { player.account != null && player.daily.size > 4 }
                        if (!reopen) {
                            saved = player.daily.take(4)
                            player.play(saved[1], saved, "daily")
                            scene.awaitUiFrame { player.playing && player.stream != null }
                            player.queueSong(saved[3], playNext = true)
                            saved = player.upcoming
                            player.seekMs(24_000)
                            scene.awaitUiFrame { player.positionMs >= 24_000 }
                            player.togglePlayback()
                            scene.awaitUiFrame { !player.playing }
                            position = player.positionMs
                            player.savePlaybackOnExit()
                        } else {
                            scene.awaitUiFrame { player.positionMs == position && player.track?.id == saved[1].id }
                            assertEquals(saved, player.upcoming)
                            assertFalse(player.playing)
                            assertNull(player.stream)
                            player.queue = true
                            scene.awaitUiFrame { scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == "queue-panel" } != null }
                            val settled = System.nanoTime() + 420_000_000L
                            scene.awaitUiFrame { System.nanoTime() >= settled }
                            check(ImageIO.write(scene.capture(), "png", File(output, "resume-queue.png")))
                            player.togglePlayback()
                            scene.awaitUiFrame { player.playing && player.positionMs in position..(position + 3000) }
                            assertEquals(saved[1].id, player.stream?.songId)
                            player.togglePlayback()
                            scene.awaitUiFrame { !player.playing }
                        }
                    }
                }
            }
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun accountLargeTextPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            for (scale in listOf(1.35f, 2f)) {
                val s = PlayerState(repository = repo)
                s.signedIn(name)
                val scene = appScene(s, 390, 844, ui, fontScale = scale)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun label(text: String) = scene.findNode {
                    text in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { value -> value.text == text }
                }
                fun ensureReadable(node: SemanticsNode) {
                    val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    check(node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
                    val layout = layouts.single()
                    assertTrue(layout.getLineBottom(layout.lineCount - 1) <= layout.size.height + 1, layout.layoutInput.text.text)
                    assertTrue(node.boundsInRoot.height >= layout.size.height - 1, layout.layoutInput.text.text)
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitUiFrame { s.daily.isNotEmpty() && s.fmTrack != null && tag("fm-cover") != null && s.account != null }
                    val settled = System.nanoTime() + 400_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settled }
                    assertTrue(scene.artwork("fm-panel").boundsInRoot.width > 310)
                    val title = label("私人 FM")!!
                    ensureReadable(title)
                    val dock = scene.artwork("dock-title")
                    dock.children.filter { SemanticsActions.GetTextLayoutResult in it.config }.forEach(::ensureReadable)
                    check(ImageIO.write(scene.capture(), "png", File(output, "home-large-text-$scale.png")))
                    val daily = generateSequence(checkNotNull(label("今日推荐"))) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(daily.config[SemanticsActions.OnClick].action!!.invoke())
                    scene.awaitUiFrame { tag("track-row-${s.daily[1].id}") != null && tag("fm-panel") == null }
                    check(ImageIO.write(scene.capture(), "png", File(output, "songs-large-text-$scale.png")))
                    val list = scene.artwork("recommendation-scroll")
                    check(list.config[SemanticsActions.ScrollToIndex].action!!.invoke(2))
                    scene.awaitUiFrame {
                        val bounds = tag("track-row-${s.daily[1].id}")?.boundsInRoot
                        bounds != null && bounds.top <= list.boundsInRoot.top + 2 && bounds.height > 80
                    }
                    val row = scene.artwork("track-row-${s.daily[1].id}")
                    fun textNodes(node: SemanticsNode): List<SemanticsNode> =
                        (if (SemanticsActions.GetTextLayoutResult in node.config) listOf(node) else emptyList()) + node.children.flatMap(::textNodes)
                    val labels = textNodes(row)
                    assertTrue(labels.size >= 3)
                    labels.forEach(::ensureReadable)
                    val duration = labels.single { node -> node.config[SemanticsProperties.Text].single().text == timestamp(s.daily[1].seconds) }
                    val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    check(duration.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout))
                    val time = layout.single()
                    assertTrue(time.getLineRight(0) - time.getLineLeft(0) <= duration.boundsInRoot.width + 1,
                        "时长 ${time.layoutInput.text} 宽 ${time.getLineRight(0) - time.getLineLeft(0)}，显示区域 ${duration.boundsInRoot}")
                    val expand = scene.findNode { it.config.getOrNull(SemanticsActions.OnClick)?.label == "展开播放器" }!!
                    check(expand.config[SemanticsActions.OnClick].action!!.invoke())
                    fun queueButton() = scene.findNode { "待播队列" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                    scene.awaitUiFrame { scene.artwork("player-surface").boundsInRoot.height >= 843 && queueButton() != null }
                    val queue = checkNotNull(queueButton())
                    assertTrue(queue.boundsInRoot.height >= 47f, "队列按钮应在窗口内完整可见 ${queue.boundsInRoot}")
                    check(ImageIO.write(scene.capture(), "png", File(output, "stage-large-text-$scale.png")))
                    check(queue.config[SemanticsActions.OnClick].action!!.invoke())
                    scene.awaitUiFrame { tag("queue-panel") != null && label("编辑待播队列") != null }
                }
            }
        }
    }

    @Test
    fun accountSavedCatalogNavigationPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            for (width in listOf(390, 700, 1440)) {
                val audio = DesktopAudioController()
                val s = PlayerState(repository = repo, root = Tab.Library, audio = audio)
                s.signedIn(name)
                s.adjustVolume(0f)
                val scene = appScene(s, width, 900, ui)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun label(value: String) = scene.findNode { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                fun click(node: SemanticsNode?) {
                    val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(target.config[SemanticsActions.OnClick].action!!.invoke())
                }
                suspend fun capture(page: String) {
                    val settled = System.nanoTime() + 650_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settled }
                    check(ImageIO.write(scene.capture(), "png", File(output, "$page-$width.png")))
                }
                AutoCloseable { scene.close(); audio.close() }.use {
                    scene.awaitUiFrame { s.savedCatalog?.pages?.values?.all { it.items.isNotEmpty() || it.complete } == true }
                    val library = checkNotNull(s.savedCatalog)
                    val artists = library.pages.getValue(SavedMedia.Artists)
                    val albums = library.pages.getValue(SavedMedia.Albums)
                    val header = "library-saved-artists"
                    if (checkNotNull(tag(header)).boundsInRoot.let { it.height < 32f || it.top > 500f }) {
                        check(scene.artwork("library-scroll").config[SemanticsActions.ScrollBy].action!!.invoke(0f, 380f))
                    }
                    scene.awaitUiFrame { tag(header)?.boundsInRoot?.height ?: 0f >= 48f }
                    capture("library-saved-media")
                    click(tag(header))
                    scene.awaitUiFrame { s.stack.last() == SavedMedia.Artists.route && tag(header) == null }
                    if (artists.items.isNotEmpty()) {
                        val first = artists.items.first()
                        val artist = "saved-artist-${first.id}"
                        scene.awaitUiFrame { tag(artist)?.boundsInRoot?.height ?: 0f >= 48f }
                        capture("saved-artists")
                        click(tag(artist))
                        scene.awaitUiFrame { s.stack.last() == "artist/${first.id}" && tag("artist-header") != null }
                        val button = "save-saved-artists-${first.id}"
                        scene.awaitUiFrame { tag(button)?.config?.getOrNull(SemanticsProperties.StateDescription) == "已收藏" }
                        assertTrue(tag(button)!!.boundsInRoot.height >= 47f)
                        capture("saved-artist-detail")
                        s.pop()
                        scene.awaitUiFrame { tag(artist) != null && tag("artist-header") == null }
                    }
                    s.pop()
                    scene.awaitUiFrame { tag("library-saved-albums") != null && tag("saved-media-grid") == null }
                    click(tag("library-saved-albums"))
                    scene.awaitUiFrame { tag("library-saved-albums") == null }
                    capture("saved-albums")
                    if (albums.items.isEmpty()) {
                        val heard = s.recent.firstOrNull { (it.albumId ?: 0uL) > 0uL && it.album.isNotBlank() }
                        if (heard != null) {
                            val art = "release-art-${heard.albumId}"
                            scene.awaitUiFrame { tag(art) != null && label("最近听过的专辑") != null }
                            click(tag(art))
                            scene.awaitUiFrame { tag("album-title") != null && s.stack.last() == "album/${heard.albumId}" }
                            val button = "save-saved-albums-${heard.albumId}"
                            scene.awaitUiFrame { tag(button)?.config?.getOrNull(SemanticsProperties.StateDescription) == "未收藏" }
                            assertTrue(tag(button)!!.boundsInRoot.height >= 47f)
                            capture("unsaved-album-detail")
                            s.pop()
                            scene.awaitUiFrame { label("查找专辑") != null && tag("album-title") == null }
                        }
                        click(label("查找专辑"))
                        scene.awaitUiFrame { s.stack.last() == Tab.Search.name }
                        assertEquals(SavedMedia.Albums.facet, s.facet)
                    } else {
                        val first = albums.items.first()
                        click(tag("release-art-${first.id}"))
                        scene.awaitUiFrame { s.stack.last() == "album/${first.id}" }
                    }
                }
            }
        }
    }

    @Test
    fun accountArtistDiscographyNavigationPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            val artist = repo.searchArtists("aiko").first { it.name.equals("aiko", ignoreCase = true) }
            for (width in listOf(390, 1440)) {
                val audio = DesktopAudioController()
                val s = PlayerState(repository = repo, audio = audio)
                s.signedIn(name)
                s.adjustVolume(0f)
                s.open("artist/${artist.id}")
                val browser = (s.currentVisit as PageVisit.Artist).browser
                val scene = appScene(s, width, 900, ui)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun click(node: SemanticsNode?) {
                    val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(target.config[SemanticsActions.OnClick].action!!.invoke())
                }
                val scroll = if (width == 390) "artist-scroll" else "artist-wide-scroll"
                fun go(index: Int) = check(scene.artwork(scroll).config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                AutoCloseable { scene.close(); audio.close() }.use {
                    scene.awaitUiFrame { tag("artist-releases-tab") != null }
                    click(tag("artist-releases-tab"))
                    scene.awaitUiFrame { browser.releases.items.size >= 24 && browser.list.layoutInfo.totalItemsCount > 4 }
                    val page = browser.releases
                    assertNull(tag("release-art-${page.items[23].id}"), "屏幕外的封面不应提前创建")
                    val firstCount = browser.list.layoutInfo.totalItemsCount
                    go(firstCount - 1)
                    scene.awaitUiFrame { page.items.size >= 36 && browser.list.layoutInfo.totalItemsCount > firstCount + 2 }
                    go(browser.list.layoutInfo.totalItemsCount - 3)
                    val done = System.nanoTime() + 600_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= done }
                    val row = browser.list.layoutInfo.visibleItemsInfo.first { it.offset > 60 && it.key.toString().startsWith("album/") }
                    val id = row.key.toString().substringAfter('/').toULong()
                    assertTrue(page.items.indexOfFirst { it.id == id } >= 24)
                    val tile = "release-art-$id"
                    val y = checkNotNull(tag(tile)).boundsInRoot.top
                    val offset = browser.list.firstVisibleItemScrollOffset
                    val index = browser.list.firstVisibleItemIndex
                    click(tag(tile))
                    scene.awaitUiFrame { tag("album-cover") != null && tag(scroll) == null }
                    s.pop()
                    scene.awaitUiFrame { tag("album-cover") == null && tag(tile)?.boundsInRoot?.top?.let { kotlin.math.abs(it - y) <= 2f } == true }
                    assertEquals(index, browser.list.firstVisibleItemIndex)
                    assertEquals(offset, browser.list.firstVisibleItemScrollOffset)
                    assertSame(page, (s.currentVisit as PageVisit.Artist).browser.releases)
                    val settled = System.nanoTime() + 700_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settled && tag("artist-section-menu") != null }
                    check(ImageIO.write(scene.capture(), "png", File(output, "artist-discography-return-$width.png")))
                    click(tag("artist-section-menu"))
                    scene.awaitUiFrame { tag("artist-jump-0") != null }
                    click(tag("artist-jump-0"))
                    scene.awaitUiFrame { !browser.showReleases }
                    go(browser.list.layoutInfo.totalItemsCount - 1)
                    val last = checkNotNull(browser.detail).tracks.last()
                    scene.awaitUiFrame { scene.findNode { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == last.name }
                    } != null }
                }
            }
        }
    }

    @Test
    fun accountCatalogMembershipPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            checkNotNull(restoreDesktopSession(repo))
            for (kind in SavedMedia.entries) {
                val page = repo.savedCatalog(kind, 0, 100)
                page.items.firstOrNull()?.let { assertTrue(repo.catalogSaved(kind, it.id), "已收藏的${kind.label}") }
                val search = when (kind) {
                    SavedMedia.Albums -> repo.searchAlbums("夜", 0, 12)
                    SavedMedia.Artists -> repo.searchArtists("坂本龍一", 0, 10)
                }
                if (!page.more) {
                    val outside = search.firstOrNull { result -> page.items.none { it.id == result.id } }
                    outside?.let { assertFalse(repo.catalogSaved(kind, it.id), "未收藏的${kind.label}") }
                }
            }
        }
    }

    @Test
    fun accountHeartCollectionPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            checkNotNull(restoreDesktopSession(repo, interactive = false))
            val owner = checkNotNull(repo.listener()).id
            val list = repo.userPlaylists().firstOrNull { it.isLikedPlaylist } ?: return@use
            val seed = repo.playlistDetail(list.id, 0, 1).tracks.firstOrNull() ?: return@use
            val songs = repo.heartTracks(owner, list.id, seed.id)
            println("心动模式返回 ${songs.size} 首")
            assertTrue(songs.isNotEmpty() && songs.all { it.id > 0uL })
        }
    }

    @Test
    fun accountRadioModesPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            checkNotNull(restoreDesktopSession(repo, interactive = false))
            val owner = checkNotNull(repo.listener()).id
            for (mode in studio.iey.data.RadioMode.entries.drop(1)) {
                val songs = repo.radioMode(owner, mode)
                println("${mode.label}返回 ${songs.size} 首")
                assertTrue(songs.isNotEmpty() && songs.all { it.id > 0uL })
            }
        }
    }

    @Test
    fun accountCloudCollectionPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            checkNotNull(restoreDesktopSession(repo, interactive = false))
            val cloud = repo.cloudTracks(checkNotNull(repo.listener()).id)
            val songs = cloud.tracks
            println("返回云盘容量 ${cloud.capacity != null}，已用空间 ${cloud.used != null}")
            assertEquals(songs.size, songs.distinctBy { it.id }.size)
            assertTrue(songs.all { it.id > 0uL && it.name.isNotBlank() })
            println("云盘共 ${songs.size} 首")
            songs.take(3).forEach { song ->
                println("音源状态 ${repo.streamInfo(song.id).availability}")
            }
        }
    }

    @Test
    fun accountSavedCatalogContractPreview() = runBlocking {
        RustIeyRepository(IeyCore()).use { repo ->
            checkNotNull(restoreDesktopSession(repo))
            SavedMedia.entries.forEach { kind ->
                val first = repo.savedCatalog(kind, 0, 4)
                assertTrue(first.items.size <= 4 && (first.total ?: first.items.size) >= first.items.size)
                assertTrue(first.items.all { it.id > 0u && it.name.isNotBlank() })
                if (first.more) {
                    val next = repo.savedCatalog(kind, first.items.size, 4)
                    assertTrue(next.items.isNotEmpty() && next.items.none { row -> first.items.any { it.id == row.id } })
                }
                println("收藏${kind.label}：总数 ${first.total}，首屏 ${first.items.size} 项，后续页 ${first.more}")
            }
        }
    }

    @Test
    fun accountLocalHistoryPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        val dir = java.nio.file.Files.createTempDirectory("iey-signed-recent-").toFile()
        try {
            RustIeyRepository(IeyCore()).use { repo ->
                val name = checkNotNull(restoreDesktopSession(repo))
                var played: TrackSummary? = null
                for (width in listOf(1280, 390)) {
                    val audio = DesktopAudioController()
                    val files = FilePlaybackSessions(dir.toOkioPath())
                    val s = PlayerState(repository = repo, audio = audio, historyStore = files)
                    s.signedIn(name)
                    s.adjustVolume(0f)
                    val scene = appScene(s, width, 850, ui)
                    fun label(value: String) = scene.findNode { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                    }
                    fun click(node: SemanticsNode?) {
                        val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(target.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    AutoCloseable { scene.close(); audio.close() }.use {
                        scene.awaitUiFrame { s.history.ready && s.daily.size > 2 && s.recent.isNotEmpty() }
                        if (width == 1280) {
                            assertTrue(s.history.value.plays.isEmpty())
                            val song = s.daily[1]
                            played = song
                            s.open("daily")
                            val tag = "track-row-${song.id}"
                            scene.awaitUiFrame { scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag } != null }
                            click(scene.artwork(tag))
                            scene.awaitUiFrame { s.playing && s.history.value.plays.firstOrNull()?.track?.id == song.id }
                            s.togglePlayback()
                            scene.awaitUiFrame { !s.playing }
                        } else {
                            assertFalse(s.history.value.enabled)
                            assertEquals(played?.id, s.history.value.plays.single().track.id)
                            assertTrue(s.recent.any { it.id == played?.id })
                        }
                        s.open("settings")
                        scene.awaitUiFrame { label("历史记录") != null }
                        click(label("历史记录"))
                        scene.awaitUiFrame { label("记录本机播放") != null && label("清空本机播放记录") != null }
                        val settled = System.nanoTime() + 500_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= settled }
                        check(ImageIO.write(scene.capture(), "png", File(output, "history-settings-$width.png")))
                        if (width == 1280) {
                            click(label("记录本机播放"))
                            scene.awaitUiFrame { !s.history.value.enabled }
                        } else {
                            click(label("清空本机播放记录"))
                            scene.awaitUiFrame { label("取消") != null }
                            click(label("取消"))
                            scene.awaitUiFrame { label("取消") == null }
                            assertEquals(1, s.history.value.plays.size)
                            click(label("清空本机播放记录"))
                            scene.awaitUiFrame { label("清空") != null }
                            click(label("清空"))
                            scene.awaitUiFrame { s.history.value.plays.isEmpty() && label("清空本机播放记录") == null }
                            assertTrue(s.recent.isNotEmpty())
                        }
                        s.savePlaybackOnExit()
                        assertEquals(s.history.value, files.readHistory(checkNotNull(s.listenerOwner)))
                        assertTrue(files.readHistory("guest").plays.isEmpty())
                    }
                }
            }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun accountCompactHomeShelfPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val audio = DesktopAudioController()
            val s = PlayerState(repository = repo, audio = audio)
            s.signedIn(checkNotNull(restoreDesktopSession(repo)))
            val scene = appScene(s, 390, 820, ui)
            fun tag(name: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == name }
            AutoCloseable { scene.close(); audio.close() }.use {
                scene.awaitUiFrame { s.playlists.size > 3 && s.daily.isNotEmpty() && s.fmTrack != null && s.recent.isNotEmpty() && s.feedStatus[Feed.Likes] == null && s.account != null && tag("home-playlists") != null }
                val first = s.playlists.first()
                scene.awaitUiFrame { s.trackPalette(s.daily.first().sleeve) != null }
                check(ImageIO.write(scene.capture(), "png", File(output, "home-returning-390.png")))
                val scroll = scene.artwork("home-scroll").config[SemanticsActions.ScrollBy].action!!
                check(scroll.invoke(0f, 720f))
                scene.awaitUiFrame {
                    val card = tag("home-playlist-${first.id}")?.boundsInRoot
                    card != null && card.height >= 92f && card.bottom <= scene.artwork("player-surface").boundsInRoot.top
                }
                check(ImageIO.write(scene.capture(), "png", File(output, "home-playlist-shelf-390.png")))
                check(scene.artwork("home-playlists").config[SemanticsActions.ScrollToIndex].action!!.invoke(3))
                val target = s.playlists[3]
                scene.awaitUiFrame { tag("home-playlist-${target.id}")?.boundsInRoot?.width ?: 0f > 165f }
                check(scene.artwork("home-playlist-${target.id}").config[SemanticsActions.OnClick].action!!.invoke())
                scene.awaitUiFrame { s.stack.last() == "list/${target.id}" && tag("home-playlists") == null }
                s.pop()
                scene.awaitUiFrame { tag("home-playlist-${target.id}")?.boundsInRoot?.width ?: 0f > 165f }
            }
        }
    }

    @Test
    fun accountSavedPlaylistsPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val nickname = checkNotNull(restoreDesktopSession(repo))
            for (width in listOf(1280, 390)) {
                val s = PlayerState(repository = repo, root = Tab.Library, darkMode = width > 600)
                s.signedIn(nickname)
                s.open("userplaylists")
                val scene = appScene(s, width, 850, ui)
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun label(value: String) = scene.findNode { node ->
                    value in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                fun click(node: SemanticsNode?) {
                    val action = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(action.config[SemanticsActions.OnClick].action!!.invoke())
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitUiFrame { s.account != null && s.libraryPlaylists.isNotEmpty() && tag("saved-playlist-grid") != null }
                    val lists = s.libraryPlaylists
                    assertTrue(lists.all { it.libraryKind != null })
                    scene.awaitUiFrame { lists.take(if (width > 600) 5 else 2).all { s.trackPalette(it.sleeve) != null } }
                    val settle = System.nanoTime() + 400_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settle }
                    val sleeves = lists.mapNotNull { tag("saved-playlist-${it.id}")?.boundsInRoot }
                    val firstRow = sleeves.filter { abs(it.top - sleeves.first().top) < 1f }
                    assertTrue(firstRow.all { abs(it.bottom - firstRow.first().bottom) < 1f })
                    assertTrue(firstRow.first().height > firstRow.first().width + 40f)
                    check(ImageIO.write(scene.capture(), "png", File(output, "my-playlists-$width.png")))
                    val first = lists.first()
                    click(tag("playlist-kind-" + first.libraryKind!!.name))
                    scene.awaitUiFrame { tag("saved-playlist-${first.id}") != null &&
                        lists.filter { it.libraryKind != first.libraryKind }.none { tag("saved-playlist-${it.id}") != null } }
                    click(label("查找我的歌单"))
                    scene.awaitUiFrame { tag("playlist-filter") != null }
                    check(scene.artwork("playlist-filter").config[SemanticsActions.SetText].action!!
                        .invoke(androidx.compose.ui.text.AnnotatedString(first.name)))
                    scene.awaitUiFrame { lists.filterNot { it.name.contains(first.name, true) || it.creatorName.orEmpty().contains(first.name, true) }
                        .none { tag("saved-playlist-${it.id}") != null } }
                    click(tag("saved-playlist-${first.id}"))
                    scene.awaitUiFrame { s.stack.last() == "list/${first.id}" && tag("saved-playlist-grid") == null }
                    if (first.libraryKind == PlaylistKind.Created && first.trackCount > 0) {
                        scene.awaitUiFrame { label("播放歌单") != null || label("暂停歌单") != null }
                        assertNull(tag("save-playlist"))
                    }
                    s.pop()
                    scene.awaitUiFrame { tag("saved-playlist-${first.id}") != null && tag("playlist-filter") != null }
                    assertEquals(first.name, scene.artwork("playlist-filter").config[SemanticsProperties.EditableText].text)
                }
            }
        }
    }

    @Test
    fun accountTemporaryTogetherPreview() = runBlocking {
        org.junit.Assume.assumeTrue("Explicitly opt in to creating a private test room", System.getenv("IEY_TEST_PRIVATE_ROOM") == "1")
        RustIeyRepository(IeyCore()).use { repo ->
            checkNotNull(restoreDesktopSession(repo))
            val owner = checkNotNull(repo.listener()).id
            org.junit.Assume.assumeTrue("An existing room belongs to the listener", repo.room(owner) == null)
            val songs = repo.dailySongs().take(3).map { it.id }
            assertTrue(songs.size >= 2)
            val room = repo.createRoom(owner)
            try {
                assertEquals(room.id, repo.room(owner)?.id)
                val invite = RoomInvitation(room.id, owner)
                assertEquals(invite, RoomInvitation.parse(invite.url()))
                repo.publishQueue(owner, room.id, songs.first(), songs, 0u)
                repo.reportRoomPlayback(owner, room.id, RoomCommand(songs[0], songs[0], "PLAY", true, 1200), 1u)
                repo.roomHeartbeat(owner, room.id, songs[0], true, 1600)
                repo.reportRoomPlayback(owner, room.id, RoomCommand(songs[0], songs[1], "GOTO", false, 3200), 2u)
                val received = withTimeout(15_000) {
                    var snapshot = repo.roomPlayback(owner, room.id, songs[1], emptyList())
                    while (snapshot.playback?.song != songs[1]) {
                        delay(500)
                        snapshot = repo.roomPlayback(owner, room.id, songs[1], emptyList())
                    }
                    snapshot
                }
                assertEquals(songs, received.order)
                val command = checkNotNull(received.playback)
                assertFalse(command.playing)
                assertEquals(3200L, command.position)
                assertEquals(songs, repo.roomTracks(owner, songs).map { it.id })
            } finally {
                repo.leaveRoom(owner, room.id)
            }
            assertNull(repo.room(owner))
        }
    }

    @Test
    fun accountPlaylistDiscoveryPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            val tags = repo.playlistCategories()
            val target = tags.first { it.name == "爵士" }
            val byHeat = repo.browsePlaylists(target.name, false, 0, 0u, 5)
            val featured = repo.browsePlaylists(target.name, true, 0, 0u, 5)
            assertTrue(byHeat.items.isNotEmpty() && featured.items.isNotEmpty())
            assertNotEquals(byHeat.items.map { it.id }, featured.items.map { it.id })
            for (width in listOf(390, 700, 1440)) {
                val s = PlayerState(repository = repo, root = Tab.Discover, darkMode = width > 600)
                s.signedIn(owner)
                val scene = appScene(s, width, 850, ui)
                fun tag(key: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == key }
                fun named(value: String) = scene.findNode { n ->
                    value in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                fun press(node: SemanticsNode?) {
                    val button = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(button.config[SemanticsActions.OnClick].action!!.invoke())
                }
                suspend fun picture(name: String) {
                    val until = System.nanoTime() + 800_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= until }
                    check(ImageIO.write(scene.capture(), "png", File(output, "playlist-$name-$width.png")))
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitUiFrame { named("歌单广场") != null }
                    press(named("歌单广场"))
                    val browse = s.discovery
                    scene.awaitUiFrame { browse.results.items.isNotEmpty() && browse.tags != null }
                    if (named("选择歌单分类，全部") != null) press(named("选择歌单分类，全部"))
                    scene.awaitUiFrame { named(target.group) != null }
                    if (tag("playlist-tag-${target.name}") == null) press(named(target.group))
                    scene.awaitUiFrame { tag("playlist-tag-${target.name}") != null }
                    if (width == 390) picture("categories")
                    press(tag("playlist-tag-${target.name}"))
                    scene.awaitUiFrame { browse.category == target.name && browse.results.items.isNotEmpty() }
                    press(named("精品"))
                    scene.awaitUiFrame { browse.featured && browse.results.items.size >= 24 }
                    assertTrue(browse.results.items.any { row -> featured.items.any { it.id == row.id } })
                    picture("discovery")
                    assertEquals(0, browse.scroll.firstVisibleItemIndex, "加载歌单后应从第一张封面开始")
                    assertEquals(0, browse.scroll.firstVisibleItemScrollOffset)
                    if (browse.results.complete) {
                        press(named("热门"))
                        scene.awaitUiFrame { !browse.featured && browse.results.items.isNotEmpty() }
                    }
                    val size = browse.results.items.size
                    browse.scroll.requestScrollToItem(size - 1)
                    val limit = System.nanoTime() + 12_000_000_000L
                    scene.awaitUiFrame { browse.results.items.size > size || browse.results.failed || System.nanoTime() > limit }
                    assertTrue(browse.results.items.size > size, "w=$width first=${browse.scroll.firstVisibleItemIndex} visible=${browse.scroll.layoutInfo.visibleItemsInfo.map { it.index }} items=$size complete=${browse.results.complete} failed=${browse.results.failed}")
                    val at = browse.scroll.firstVisibleItemIndex
                    val row = browse.results.items[at]
                    press(tag("browse-playlist-${row.id}"))
                    scene.awaitUiFrame { s.stack.last() == "list/${row.id}" && tag("discovery-results") == null }
                    s.pop()
                    scene.awaitUiFrame { tag("browse-playlist-${row.id}") != null }
                    assertEquals(at, browse.scroll.firstVisibleItemIndex)
                    assertEquals(target.name, browse.category)
                }
            }
        }
    }

    @Test
    fun accountListenerPagePreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            for (width in listOf(1280, 900, 390)) {
                val s = PlayerState(repository = repo, darkMode = width == 1280)
                s.signedIn(name)
                s.selectTab(Tab.Profile)
                val scene = appScene(s, width, 850, ui)
                try {
                    fun tag(id: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                    scene.awaitUiFrame { s.listenerDetails != null && s.libraryPlaylists.isNotEmpty() && s.recent.isNotEmpty() }
                    val cover = assertNotNull(tag("listener-cover")).boundsInRoot
                    if (!s.listenerDetails?.backgroundUrl.isNullOrBlank()) {
                        val picture = assertNotNull(tag("listener-background")).boundsInRoot
                        assertEquals(cover.right, picture.right, 1f)
                        assertEquals(cover.top, picture.top, 1f)
                        assertEquals(cover.bottom, picture.bottom, 1f)
                        if (width >= 600) {
                            assertTrue(picture.left >= cover.left + cover.width * .50f)
                            assertTrue(assertNotNull(tag("listener-stats")).boundsInRoot.top >= cover.bottom)
                            val viewport = assertNotNull(tag("page-viewport")).boundsInRoot
                            assertTrue(cover.top > viewport.top)
                            assertTrue(cover.right < viewport.right)
                        } else assertEquals(cover.left, picture.left, 1f)
                    }
                    if (width == 1280) assertTrue(cover.width > 850)
                    val until = System.nanoTime() + 1_700_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= until }
                    check(ImageIO.write(scene.capture(), "png", File(output, "listener-home-$width.png")))
                    val first = s.libraryPlaylists.first()
                    if (tag("listener-list-${first.id}") == null) {
                        check(tag("listener-page")!!.config[SemanticsActions.ScrollToIndex].action!!.invoke(
                            if (s.savedCatalog == null) 2 else 3))
                        scene.awaitUiFrame { tag("listener-list-${first.id}") != null }
                    }
                    assertTrue(tag("listener-list-${first.id}")!!.config[SemanticsActions.OnClick].action!!.invoke())
                    scene.awaitUiFrame { s.stack.last() == "list/${first.id}" }
                    s.pop()
                    scene.awaitUiFrame { tag("listener-page") != null }
                    check(tag("listener-page")!!.config[SemanticsActions.ScrollToIndex].action!!.invoke(0))
                    scene.awaitUiFrame { tag("listener-likes") != null }
                    assertTrue(tag("listener-likes")!!.config[SemanticsActions.OnClick].action!!.invoke())
                    scene.awaitUiFrame { s.stack.last() == "liked" }
                } finally { scene.close() }
            }
        }
    }

    @Test
    fun accountDailyEditionPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            val today = studio.iey.data.today()
            val previous = repo.recommendationDates().first { it < today }
            val past = repo.pastSelection(previous)
            assertTrue(past.tracks.isNotEmpty())
            for (width in listOf(390, 700, 1440)) {
                val audio = DesktopAudioController()
                val s = PlayerState(repository = repo, audio = audio, darkMode = width != 390)
                s.adjustVolume(0f)
                s.signedIn(name)
                s.open("daily")
                val scene = appScene(s, width, 850, ui)
                fun label(value: String) = scene.findNode { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value } }
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun click(node: SemanticsNode?) {
                    val target = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(target.config[SemanticsActions.OnClick].action!!.invoke())
                }
                suspend fun capture(file: String) {
                    val until = System.nanoTime() + 650_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= until }
                    check(ImageIO.write(scene.capture(), "png", File(output, file)))
                }
                AutoCloseable { scene.close(); audio.close() }.use {
                    scene.awaitUiFrame { s.daily.isNotEmpty() && tag("track-row-${s.daily.first().id}") != null }
                    assertTrue(s.dailyReasons.keys.all { id -> s.daily.any { it.id == id } })
                    capture("daily-edition-$width.png")
                    click(tag("edition-archive"))
                    scene.awaitUiFrame { tag("edition-date-$previous") != null }
                    click(tag("edition-date-$previous"))
                    scene.awaitUiFrame { tag("track-row-${past.tracks.first().id}") != null && label("${past.tracks.size} 首　${studio.iey.feature.listeningDuration(past.tracks.sumOf { it.durationMs } / 1000)}") != null }
                    click(tag("edition-play"))
                    assertEquals(past.tracks.map { it.id }, s.upcoming.map { it.id })
                    assertEquals("daily/$previous", s.queueSource)
                    capture("past-edition-$width.png")
                    click(tag("edition-archive"))
                    scene.awaitUiFrame { label("今天") != null }
                    click(label("今天"))
                    scene.awaitUiFrame { tag("track-row-${s.daily.first().id}") != null }
                    assertEquals("daily/$previous", s.queueSource)
                }
            }
        }
    }

    @Test
    fun accountPlaylistDestinationPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val nickname = checkNotNull(restoreDesktopSession(repo))
            val source = repo.personalizedPlaylists(3).first()
            val song = repo.playlistDetail(source.id, limit = 3).tracks.first()
            for ((w, h) in listOf(390 to 850, 1440 to 850)) {
                val s = PlayerState(repository = repo, darkMode = w == 1440)
                s.signedIn(nickname)
                s.openPlaylist(source)
                val scene = appScene(s, w, h, ui)
                fun named(value: String) = scene.findNode { n ->
                    value in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                suspend fun press(value: String) {
                    scene.awaitUiFrame { named(value) != null }
                    val button = generateSequence(checkNotNull(named(value))) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(button.config[SemanticsActions.OnClick].action!!.invoke())
                }
                AutoCloseable { scene.close() }.use {
                    press("${song.name}的更多操作")
                    press("收藏到歌单")
                    scene.awaitUiFrame { s.libraryListsReady && s.editablePlaylists.isNotEmpty() && named("关闭歌单选择") != null }
                    val first = s.editablePlaylists.first()
                    val row = scene.findNode { it.config.getOrNull(SemanticsActions.OnClick)?.label == "收藏到${first.name}" }
                    assertTrue(checkNotNull(row).boundsInRoot.height >= 48f)
                    assertTrue(s.editablePlaylists.none { it.isLikedPlaylist || it.libraryKind == PlaylistKind.Saved })
                    val until = System.nanoTime() + 700_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= until }
                    check(ImageIO.write(scene.capture(), "png", File(output, "save-song-$w.png")))
                    press("新建歌单")
                    scene.awaitUiFrame { named("创建并收藏") != null }
                    val field = scene.artwork("new-playlist-name")
                    check(field.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString("下雨的通勤路")))
                    press("仅自己可见")
                    assertFalse(checkNotNull(s.playlistDraft).privateList)
                    val opened = System.nanoTime() + 400_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= opened }
                    check(ImageIO.write(scene.capture(), "png", File(output, "create-playlist-$w.png")))
                    press("取消")
                    press("关闭歌单选择")
                    scene.awaitUiFrame { s.playlistDestination == null && named("关闭歌单选择") == null }
                    assertEquals("list/${source.id}", s.stack.last())
                    s.open("userplaylists")
                    press("新建歌单")
                    scene.awaitUiFrame { named("创建") != null }
                    assertTrue(checkNotNull(s.playlistDraft).privateList)
                    press("取消")
                    assertEquals("userplaylists", s.stack.last())
                }
            }
        }
    }

    @Test
    fun accountAudioFormatPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            val song = repo.dailySongs().sortedByDescending { it.album.length }.first {
                val stream = repo.streamInfo(it.id)
                stream.availability == Availability.Playable && stream.format.codec != null && stream.format.bitrateBps != null
            }
            for ((w, h, scale) in listOf(Triple(390, 850, 1f), Triple(1440, 850, 1f), Triple(800, 420, 1.8f))) {
                DesktopAudioController().use { audio ->
                    val s = PlayerState(repository = repo, audio = audio, darkMode = w > 600)
                    s.signedIn(owner)
                    s.adjustVolume(0f)
                    val scene = appScene(s, w, h, ui, fontScale = scale)
                    fun name(value: String) = scene.findNode { n ->
                        value in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                    }
                    AutoCloseable { scene.close() }.use {
                        s.play(song, listOf(song), "format-test")
                        s.expansionTarget = 1f
                        scene.awaitUiFrame { s.playing && name("更多播放操作") != null }
                        check(name("更多播放操作")!!.config[SemanticsActions.OnClick].action!!.invoke())
                        scene.awaitUiFrame { name("音质") != null }
                        val action = generateSequence(name("音质")) { it.parent }.first { SemanticsActions.OnClick in it.config }
                        check(action.config[SemanticsActions.OnClick].action!!.invoke())
                        scene.awaitUiFrame { name("返回歌曲操作") != null }
                        scene.awaitUiFrame { name("展开音频参数") != null }
                        check(name("展开音频参数")!!.config[SemanticsActions.OnClick].action!!.invoke())
                        scene.awaitUiFrame { name("编码") != null }
                        val panel = scene.artwork("audio-info-panel")
                        val until = System.nanoTime() + 600_000_000L
                        scene.awaitUiFrame { System.nanoTime() >= until }
                        val bounds = panel.boundsInRoot
                        assertTrue(bounds.left >= 0 && bounds.right <= w + 1 && bounds.bottom <= h + 1)
                        val format = checkNotNull(s.stream).format
                        assertNotNull(name(checkNotNull(format.codec)))
                        format.sampleRateHz?.let { assertNotNull(name(studio.iey.feature.kilohertz(it))) }
                        assertNotNull(name("${(checkNotNull(format.bitrateBps).toLong() + 500L) / 1000L} kbps"))
                        format.sizeBytes?.takeIf { it > 0 }?.let {
                            assertNotNull(scene.findNode { node ->
                                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                                    .any { it.startsWith("文件大小 ") }
                            })
                        }
                        check(ImageIO.write(scene.capture(), "png", File(output, "audio-source-$w.png")))
                        if (scale > 1f) {
                            val scroll = generateSequence(panel) { it.parent }.first { SemanticsActions.ScrollBy in it.config }
                            check(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 500f))
                            scene.awaitUiFrame { name("返回歌曲操作") != null }
                            assertTrue(name("返回歌曲操作")!!.boundsInRoot.height >= 48f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun accountIndependentTabsPreview() = runBlocking(ui) {
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            val chart = repo.playlistDetail(3778678u, limit = 45)
            for (width in listOf(390, 1440)) {
                val s = PlayerState(repository = repo, root = Tab.Discover)
                s.signedIn(owner)
                val scene = appScene(s, width, 850, ui)
                fun row(i: Int) = scene.findNode { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty()
                    .any { it.text == chart.tracks[i].name } && n.boundsInRoot.height > 0f }
                fun scroll() = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == "playlist-scroll" }
                suspend fun readAt(i: Int): Float {
                    scene.awaitUiFrame { row(0) != null }
                    check(checkNotNull(scroll()).config[SemanticsActions.ScrollToIndex].action!!.invoke(i + 2))
                    scene.awaitUiFrame { row(i + 1) != null }
                    return row(i + 1)!!.boundsInRoot.top
                }
                suspend fun settle() {
                    val until = System.nanoTime() + 600_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= until }
                }
                AutoCloseable { scene.close() }.use {
                    s.openPlaylist(chart.summary)
                    val deep = readAt(29)
                    s.selectTab(Tab.Library)
                    scene.awaitUiFrame { scroll() == null }
                    s.openPlaylist(chart.summary)
                    val near = readAt(7)
                    s.selectTab(Tab.Discover)
                    settle()
                    assertEquals("list/${chart.summary.id}", s.stack.last())
                    assertNotNull(row(30), "切回发现后应保留在榜单第 31 首")
                    assertTrue(abs(row(30)!!.boundsInRoot.top - deep) < 2f)
                    s.pop()
                    scene.awaitUiFrame { scroll() == null }
                    s.selectTab(Tab.Library)
                    settle()
                    assertNotNull(row(8), "从曲库打开的同一歌单应独立保留在第 9 首")
                    assertTrue(abs(row(8)!!.boundsInRoot.top - near) < 2f)
                    s.selectTab(Tab.Library)
                    assertEquals(listOf(Tab.Library.name), s.stack.toList())
                    scene.awaitUiFrame { scroll() == null }
                    s.selectTab(Tab.Discover)
                    assertEquals(listOf(Tab.Discover.name), s.stack.toList())
                }
            }
        }
    }

    @Test
    fun accountMusicLinksPreview() = runBlocking(ui) {
        val clipboard = java.awt.datatransfer.Clipboard("IEY link test")
        val links = desktopMusicLinks { clipboard }
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            val list = repo.personalizedPlaylists(3).first()
            val songs = repo.playlistDetail(list.id, limit = 12).tracks
            val song = songs.first { it.albumId != null && it.artistRefs.isNotEmpty() }
            for (width in listOf(390, 1440)) {
                val s = PlayerState(repository = repo)
                s.signedIn(owner)
                s.openPlaylist(list)
                val scene = appScene(s, width, 850, ui, musicLinks = links)
                fun named(value: String) = scene.findNode { n ->
                    value in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                suspend fun press(label: String) {
                    scene.awaitUiFrame { named(label) != null }
                    val button = generateSequence(checkNotNull(named(label))) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(button.config[SemanticsActions.OnClick].action!!.invoke())
                }
                suspend fun copy(label: String, expected: String) {
                    press(label)
                    assertEquals(expected, clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor))
                }
                AutoCloseable { scene.close() }.use {
                    copy("复制歌单链接", "https://music.163.com/playlist?id=${list.id}")
                    press("${song.name}的更多操作")
                    copy("复制歌曲链接", "https://music.163.com/song?id=${song.id}")
                    s.openAlbum(CatalogEntry(song.albumId!!, song.album, song.coverUrl))
                    copy("复制专辑链接", "https://music.163.com/album?id=${song.albumId}")
                    val artist = song.artistRefs.first()
                    s.open("artist/${artist.id}")
                    copy("复制歌手链接", "https://music.163.com/artist?id=${artist.id}")
                }
            }
        }
    }

    @Test
    fun accountSleepTimerPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            val songs = buildList {
                for (song in repo.dailySongs()) {
                    if (repo.streamInfo(song.id).availability == Availability.Playable) add(song)
                    if (size == 2) break
                }
            }
            assertEquals(2, songs.size)
            for (width in listOf(390, 1440)) DesktopAudioController().use { audio ->
                val s = PlayerState(repository = repo, audio = audio)
                s.signedIn(owner)
                s.adjustVolume(0f)
                val scene = appScene(s, width, 850, ui)
                fun named(value: String) = scene.findNode { n ->
                    value in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                fun press(node: SemanticsNode?) {
                    val button = generateSequence(checkNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(button.config[SemanticsActions.OnClick].action!!.invoke())
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitUiFrame { s.daily.isNotEmpty() }
                    s.play(songs[0], songs, "timer")
                    s.expansionTarget = 1f
                    suspend fun showTimer(label: String) {
                        scene.awaitUiFrame { named(label) != null || named("更多播放操作") != null }
                        if (named(label) == null) press(named("更多播放操作"))
                        scene.awaitUiFrame { named(label) != null }
                    }
                    scene.awaitUiFrame { s.playing }
                    showTimer("定时停止播放")
                    press(named("定时停止播放"))
                    scene.awaitUiFrame { named("播完这首歌") != null }
                    val settle = System.nanoTime() + 550_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settle }
                    check(ImageIO.write(scene.capture(), "png", File(output, "sleep-timer-$width.png")))
                    press(named("15 分钟后"))
                    showTimer("定时停止播放，15 分钟")
                    press(named("定时停止播放，15 分钟"))
                    scene.awaitUiFrame { named("取消定时") != null }
                    press(named("取消定时"))
                    scene.awaitUiFrame { s.sleepTimer == null }
                    showTimer("定时停止播放")
                    press(named("定时停止播放"))
                    scene.awaitUiFrame { named("播完这首歌") != null }
                    press(named("播完这首歌"))
                    assertIs<SleepTimer.AfterSong>(s.sleepTimer)
                    s.seekMs(songs[0].durationMs - 1200L)
                    scene.awaitUiFrame { !s.playing && s.sleepTimer == null }
                    assertEquals(songs[0].id, s.track?.id)
                    assertEquals(songs[0].durationMs, s.positionMs)
                    s.togglePlayback()
                    scene.awaitUiFrame { s.playing && s.track?.id == songs[1].id }
                    s.changeSleepTimer(SleepTimer.Deadline(750.milliseconds))
                    s.expansionTarget = 0f
                    scene.awaitUiFrame { s.sleepTimer == null && !s.playing }
                    val position = s.positionMs
                    val until = System.nanoTime() + 650_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= until }
                    assertTrue(abs(s.positionMs - position) < 300)
                    s.togglePlayback()
                    scene.awaitUiFrame { s.playing && s.positionMs > position }
                }
            }
        }
    }

    @Test
    fun accountNavigationTargetsPreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa"))
        RustIeyRepository(IeyCore()).use { repo ->
            val owner = checkNotNull(restoreDesktopSession(repo))
            for ((width, height) in listOf(1440 to 880, 1280 to 435, 700 to 850, 390 to 844)) {
                val s = PlayerState(repository = repo, darkMode = width != 700)
                s.signedIn(owner)
                val scene = appScene(s, width, height, ui, PlaybackKeyboard(mac = true))
                fun tag(value: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == value }
                fun text(value: String) = scene.findNode { n ->
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                fun action(value: String) = scene.findNode { it.config.getOrNull(SemanticsActions.OnClick)?.label == value }
                fun pointer(position: Offset, type: PointerType) {
                    scene.sendPointerEvent(PointerEventType.Press, position, type = type)
                    scene.sendPointerEvent(PointerEventType.Release, position, type = type)
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitUiFrame { s.daily.isNotEmpty() && s.libraryPlaylists.isNotEmpty() && tag("search-pill") != null }
                    assertEquals(48f, scene.artwork("search-pill").boundsInRoot.height)
                    if (width >= 600) assertNotNull(text("⌘ K"))
                    if (height < 500) {
                        val last = s.libraryPlaylists.last()
                        val scroller = scene.artwork("navigation-rail").subtree().single { SemanticsActions.ScrollToIndex in it.config }
                        check(scroller.config[SemanticsActions.ScrollToIndex].action!!.invoke(s.libraryPlaylists.size))
                        scene.awaitUiFrame { (tag("rail-art-${last.id}")?.boundsInRoot?.height ?: 0f) == 32f }
                        pointer(scene.artwork("rail-art-${last.id}").boundsInRoot.center, PointerType.Mouse)
                        scene.awaitUiFrame { s.stack.last() == "list/${last.id}" }
                        s.pop()
                    }
                    val song = s.daily.first { it.albumId != null && it.album.isNotBlank() && it.artistRefs.size == 1 }
                    s.play(song, s.daily, "daily")
                    s.expansionTarget = 1f
                    scene.awaitUiFrame { action("查看专辑") != null && scene.artwork("player-surface").boundsInRoot.height >= height - 1 }
                    val settle = System.nanoTime() + 450_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settle }
                    val album = assertNotNull(action("查看专辑")).boundsInRoot
                    val artist = assertNotNull(action("查看歌手主页")).boundsInRoot
                    assertTrue(artist.height >= 47f && album.height >= 47f && artist.right <= album.left, "$width: $artist $album")
                    val type = if (width < 600) PointerType.Touch else PointerType.Mouse
                    val point = Offset(album.left + 3f, album.center.y)
                    scene.sendPointerEvent(PointerEventType.Move, point, type = type)
                    val hover = System.nanoTime() + 200_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= hover }
                    check(ImageIO.write(scene.capture(), "png", File(output, "player-credit-targets-$width.png")))
                    pointer(point, type)
                    scene.awaitUiFrame { s.stack.last() == "album/${song.albumId}" && s.expansionTarget == 0f }
                    s.pop()
                    s.expansionTarget = 1f
                    scene.awaitUiFrame { action("查看歌手主页") != null && scene.artwork("player-surface").boundsInRoot.height >= height - 1 }
                    val target = assertNotNull(action("查看歌手主页")).boundsInRoot
                    pointer(Offset(target.left + 3f, target.center.y), type)
                    scene.awaitUiFrame { s.stack.last() == "artist/${song.artistRefs.single().id}" && s.expansionTarget == 0f }
                }
            }
        }
    }

    @Test
    fun accountKeyboardGuidePreview() = runBlocking(ui) {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val name = checkNotNull(restoreDesktopSession(repo))
            for ((width, height) in listOf(1280 to 850, 700 to 850)) {
                val s = PlayerState(repository = repo, root = Tab.Profile, darkMode = width > 1000).apply { open("settings") }
                s.signedIn(name)
                val scene = appScene(s, width, height, ui, PlaybackKeyboard(mac = true))
                fun label(value: String) = scene.findNode { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
                }
                AutoCloseable { scene.close() }.use {
                    scene.awaitUiFrame { s.account?.avatarUrl != null && label("键盘快捷键") != null }
                    val row = generateSequence(label("键盘快捷键")) { it.parent }.first { SemanticsActions.OnClick in it.config }
                    check(row.config[SemanticsActions.OnClick].action!!.invoke())
                    scene.awaitUiFrame { label("降低音量") != null && label("打开设置") != null }
                    val settled = System.nanoTime() + 450_000_000L
                    scene.awaitUiFrame { System.nanoTime() >= settled }
                    check(ImageIO.write(scene.capture(), "png", File(output, "keyboard-$width.png")))
                }
            }
        }
    }

    @Test
    fun accountSettingsPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val nickname = runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) }
            DesktopAudioController(DesktopAudioEngine()).use { audio ->
                for ((width, height) in listOf(1280 to 850, 700 to 850, 390 to 844)) {
                    val s = PlayerState(root = Tab.Profile, repository = repo, audio = audio).apply { open("settings") }
                    s.signedIn(nickname)
                    val scene = appScene(s, width, height)
                    fun label(text: String) = scene.findNode { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
                    }
                    fun click(text: String) {
                        val item = generateSequence(checkNotNull(label(text))) { it.parent }
                            .first { SemanticsActions.OnClick in it.config }
                        check(item.config[SemanticsActions.OnClick].action!!.invoke())
                    }
                    fun save(page: String) {
                        val settled = System.nanoTime() + 520_000_000L
                        scene.awaitFrame { System.nanoTime() >= settled }
                        check(ImageIO.write(scene.capture(), "png", File(output, "preferences-$width-$page.png")))
                    }
                    try {
                        scene.awaitFrame { s.account?.avatarUrl != null && label("歌词显示") != null }
                        val avatar = scene.artwork("account-avatar")
                        val source = scene.cdnCover("account-avatar", checkNotNull(s.account?.avatarUrl))
                        scene.awaitFrame { coverError(scene.capture(), avatar, source) < 18 }
                        save("index")
                        if (label("明暗模式") == null) click("外观与动效")
                        scene.awaitFrame { label("跟随系统") != null }
                        click("浅色")
                        scene.awaitFrame { !s.dark }
                        save("theme")
                        click("跟随系统")
                        scene.awaitFrame { s.dark }
                        if (width < 1000) {
                            s.pop()
                            scene.awaitFrame { label("歌词显示") != null }
                        }
                        click("歌词显示")
                        scene.awaitFrame { label("逐字高亮") != null && s.verses != null }
                        click("显示译文")
                        scene.awaitFrame { !s.lyricTranslations }
                        click("显示译文")
                        scene.awaitFrame { s.lyricTranslations }
                        click("歌词字号")
                        scene.awaitFrame { label("大") != null }
                        click("大")
                        scene.awaitFrame { s.lyricSize == studio.iey.theme.LyricSize.Large }
                        save("lyrics")
                        if (width < 1000) {
                            s.pop()
                            scene.awaitFrame { label("启动与播放") != null }
                        }
                        click("启动与播放")
                        scene.awaitFrame { label("首选音质") != null }
                        save("playback")
                    } finally {
                        scene.close()
                    }
                }
            }
        }
    }

    @Test
    fun accountArtistPreview() {
        val output = File(System.getProperty("iey.qa")).apply { mkdirs() }
        RustIeyRepository(IeyCore()).use { repo ->
            val player = PlayerState(repository = repo)
            player.signedIn(runBlocking { repo.restoreSession(checkNotNull(desktopLoginStore.read())) })
            verifyArtistLayout(repo, player, output)
        }
    }

    private fun verifyArtistLayout(repo: IeyRepository, player: PlayerState, output: File) {
        val artist = runBlocking { repo.searchArtists("あたらよ").first { it.name == "あたらよ" } }
        val releases = runBlocking { repo.artistAlbums(artist.id, 0, 5) }
        check(releases.size >= 5 && releases.first().publishedMs != null)
        val detail = runBlocking { repo.artistTopSongs(artist.id) }
        for ((width, height) in listOf(1280 to 850, 700 to 850, 390 to 844)) {
            player.open("artist/${artist.id}")
            val scene = appScene(player, width, height)
            fun hasTag(tag: String) = scene.findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag } != null
            fun save(section: String) {
                val settled = System.nanoTime() + 600_000_000L
                scene.awaitFrame { System.nanoTime() >= settled }
                check(ImageIO.write(scene.capture(), "png", File(output, "atarayo-$width-$section.png")))
            }
            try {
                scene.awaitFrame { hasTag("artist-bio") && hasTag("catalog-portrait") }
                val portrait = scene.artwork("catalog-portrait")
                val firstTrack = detail.tracks.first()
                scene.awaitFrame { player.trackPalette(firstTrack.sleeve) != null }
                val stacked = hasTag("artist-scroll")
                val photoUrl = if (width == 390) detail.portraitUrl ?: detail.entry.coverUrl else detail.entry.coverUrl
                val original = cdnImage(checkNotNull(photoUrl))
                val cover = artistPhoto(original)
                if (!stacked) {
                    val ratio = cover.width.toFloat() / cover.height
                    scene.awaitFrame { abs(portrait.size.width - portrait.size.height * ratio) <= 2f }
                }
                val photoReference = crop(portrait.size, cover)
                scene.awaitFrame { coverError(scene.capture(), portrait, photoReference, blurredBottom = stacked) < 18 }
                val bounds = portrait.boundsInRoot
                assertEquals(scene.artwork("content-canvas").boundsInRoot.top, bounds.top)
                fun verifyEdges() {
                    val frame = scene.capture()
                    fun topRowRange(image: BufferedImage, x: Int, y: Int, width: Int): Int {
                        val pixels = (3..9).map { image.getRGB(x + width * it / 10, y) }
                        return (0..16 step 8).maxOf { bit ->
                            val channel = pixels.map { it shr bit and 255 }
                            channel.max() - channel.min()
                        }
                    }
                    if (topRowRange(original, 0, 0, original.width) < 8 &&
                        topRowRange(original, 0, original.height / 9, original.width) > 50) {
                        assertTrue(topRowRange(frame, bounds.left.roundToInt(), bounds.top.roundToInt() + 2,
                            bounds.width.roundToInt()) > 24, "原图横边仍出现在页面顶部 $width")
                    }
                    // Check actual top-row pixels away from the back control, corners and left feather.
                    for (fraction in listOf(.48f, .66f, .80f)) {
                        val x = (bounds.width * fraction).roundToInt()
                        val actual = frame.getRGB(bounds.left.roundToInt() + x, bounds.top.roundToInt() + 2)
                        val expected = photoReference.getRGB(x, 2)
                        for (shift in 0..16 step 8)
                            assertTrue(abs((actual shr shift and 255) - (expected shr shift and 255)) < 28, "封面上沿 $width")
                    }
                    if (stacked) {
                        val x = (bounds.left + bounds.width * .82f).roundToInt()
                        val bottom = bounds.bottom.roundToInt()
                        assertEquals(frame.getRGB(x, bottom + 3), frame.getRGB(x, bottom - 2), "封面下沿 $width")
                    }
                }
                if (width == 390) scene.verifyArtistCollapse(output)
                save("songs")
                verifyEdges()
                player.dark = false
                save("songs-light")
                verifyEdges()
                player.dark = true
                val tabText = checkNotNull(scene.findNode { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "专辑" }
                })
                val tab = generateSequence(tabText) { it.parent }.first { SemanticsActions.OnClick in it.config }
                check(tab.config[SemanticsActions.OnClick].action!!.invoke())
                val firstTag = "release-art-${releases.first().id}"
                scene.awaitFrame { hasTag(firstTag) }
                val art = scene.artwork(firstTag)
                val second = scene.artwork("release-art-${releases[1].id}")
                check(art.size.width >= 136 && art.size.width == art.size.height)
                check(art.positionInRoot.y == second.positionInRoot.y)
                val reference = scene.cdnCover(firstTag, checkNotNull(releases.first().coverUrl))
                scene.awaitFrame { coverError(scene.capture(), art, reference) < 16 }
                save("albums")
                player.open("settings")
                scene.awaitFrame { hasTag("profile-account") && !hasTag(firstTag) }
                val settings = scene.artwork("settings-list")
                assertTrue(settings.subtree().none { node ->
                    val labels = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                    labels.any { "音量" in it || "静音" in it }
                })
                if (width >= 1000) {
                    val avatar = scene.artwork("account-avatar")
                    val actual = scene.cdnCover("account-avatar", checkNotNull(player.account?.avatarUrl))
                    scene.awaitFrame { coverError(scene.capture(), avatar, actual) < 16 }
                }
                val settled = System.nanoTime() + 650_000_000L
                scene.awaitFrame { System.nanoTime() >= settled }
                check(ImageIO.write(scene.capture(), "png", File(output, "settings-$width.png")))
                if (width >= 1000) {
                    player.dark = false
                    val light = System.nanoTime() + 900_000_000L
                    scene.awaitFrame { System.nanoTime() >= light }
                    check(ImageIO.write(scene.capture(), "png", File(output, "settings-light-$width.png")))
                    player.dark = true
                }
                fun volume() = scene.findNode { node ->
                    "调节音量" in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "调节音量" }
                }
                if (volume() == null) {
                    val title = scene.artwork("dock-title").boundsInRoot
                    val point = Offset(title.center.x, title.top + 3f)
                    scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Touch)
                    scene.render(System.nanoTime()).close()
                    scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Touch)
                    fun more() = scene.findNode { "更多播放操作" in
                        it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                    scene.awaitFrame { hasTag("stage-title") && (volume() != null || more() != null) }
                    if (volume() == null) {
                        check(more()!!.config[SemanticsActions.OnClick].action!!.invoke())
                        scene.awaitFrame { volume() != null }
                    }
                }
                val volumeButton = generateSequence(assertNotNull(volume())) { it.parent }
                    .first { SemanticsActions.OnClick in it.config }
                assertTrue(volumeButton.config[SemanticsActions.OnClick].action!!.invoke())
                scene.awaitFrame { scene.findNode { node ->
                    "播放音量" in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                        SemanticsActions.SetProgress in node.config
                } != null }
            } finally {
                scene.close()
            }
        }
    }

    private fun ImageComposeScene.verifyArtistCollapse(output: File) {
        val initial = artwork("catalog-portrait").boundsInRoot
        val header = artwork("artist-header").boundsInRoot
        assertEquals(0f, initial.left)
        assertEquals(0f, initial.top)
        assertEquals(390f, initial.right)
        val title = artwork("artist-title").boundsInRoot
        val folder = File(output, "artist-motion").apply { mkdirs() }
        var frame = 0
        fun snapshot() {
            ImageIO.write(capture(), "png", File(folder, "%03d.png".format(frame++)))
        }
        fun touch(event: PointerEventType, y: Float) {
            sendPointerEvent(event, Offset(167f, y), type = PointerType.Touch)
            render(System.nanoTime()).close()
        }
        // A swipe that begins on the portrait must also drive the list, in both directions.
        val start = initial.center.y
        touch(PointerEventType.Press, start)
        for (step in 1..6) touch(PointerEventType.Move, start - step * 12)
        assertTrue(artwork("catalog-portrait").size.width < initial.width - 8)
        for (step in 5 downTo -2) touch(PointerEventType.Move, start - step * 12)
        Thread.sleep(150)
        touch(PointerEventType.Release, start + 24)
        awaitFrame { artwork("catalog-portrait").boundsInRoot == initial }

        val body = header.bottom + 180f
        touch(PointerEventType.Press, body)
        snapshot()
        val travel = header.height - 56f + 70f
        var lastWidth = initial.width
        var middleWidth = 0f
        for (step in 1..24) {
            touch(PointerEventType.Move, body - travel * step / 24)
            snapshot()
            val width = artwork("catalog-portrait").boundsInRoot.width
            assertTrue(width <= lastWidth, "portrait grew while collapsing at step $step")
            lastWidth = width
            if (step == 10) middleWidth = width
            if (step == 21 || step == 24) {
                val pinned = artwork("catalog-portrait").boundsInRoot
                assertEquals(38f, pinned.width)
                assertEquals(pinned.width, pinned.height)
                assertEquals(0f, artwork("artist-header").boundsInRoot.top)
                assertTrue(artwork("artist-title").boundsInRoot.left > pinned.right)
            }
        }
        for (step in 23 downTo -2) {
            touch(PointerEventType.Move, body - travel * step / 24)
            snapshot()
            val width = artwork("catalog-portrait").boundsInRoot.width
            assertTrue(width >= lastWidth, "portrait shrank while expanding at step $step")
            lastWidth = width
            if (step == 10) assertEquals(middleWidth, width, 2f)
        }
        Thread.sleep(150)
        touch(PointerEventType.Release, body + travel / 12)
        awaitFrame { artwork("catalog-portrait").boundsInRoot == initial }
        assertEquals(title, artwork("artist-title").boundsInRoot)
    }

    private fun appScene(player: PlayerState, width: Int = 1440, height: Int = 900,
        context: kotlin.coroutines.CoroutineContext = Dispatchers.Unconfined, keyboard: PlaybackKeyboard? = null, fontScale: Float = 1f,
        musicLinks: MusicLinkAction = desktopMusicLinks()) =
        ImageComposeScene(
            width,
            height,
            density = androidx.compose.ui.unit.Density(1f, fontScale),
            coroutineContext = context,
            content = {
                val owner = rememberNavigationEventDispatcherOwner(parent = null)
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner, LocalPlaybackKeyboard provides keyboard,
                    LocalMusicLinks provides musicLinks) {
                    IeyApp(player)
                }
            },
        )

    private fun ImageComposeScene.cdnCover(tag: String, url: String) = crop(artwork(tag).size, cdnImage(url))

    private fun artistPhoto(source: BufferedImage): BufferedImage {
        val top = artistCoverTop(source.width, source.height, source::getRGB)
        return source.getSubimage(0, top, source.width, source.height - top)
    }

    private fun cdnImage(url: String): BufferedImage {
        val uri = URI(url)
        assertTrue(uri.host.matches(Regex("""p[0-9]+\.music\.126\.net""")), url)
        val connection =
            uri.toURL().openConnection().apply {
                connectTimeout = 10_000
                readTimeout = 15_000
            }
        return connection.getInputStream().use {
            checkNotNull(ImageIO.read(it))
        }
    }

    private fun ImageComposeScene.capture(): BufferedImage =
        render(System.nanoTime()).use { image ->
            image.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
        }

    // Keep scene traversal, disposal and Compose effects on the Swing UI thread.
    private fun ImageComposeScene.hoverChart(id: ULong) {
        sendPointerEvent(PointerEventType.Move, artwork("chart-tab-$id").boundsInRoot.center, type = PointerType.Mouse)
    }

    private suspend fun ImageComposeScene.awaitUiFrame(ready: () -> Boolean) {
        withTimeout(45_000) {
            do {
                render(System.nanoTime()).close()
                if (ready()) break
                delay(40)
            } while (true)
        }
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

    private fun ImageComposeScene.artwork(tag: String) =
        checkNotNull(findNode { it.config.getOrNull(SemanticsProperties.TestTag) == tag }) {
            "找不到封面 $tag"
        }

    // Reproduce ContentScale.Crop from the independently downloaded CDN image.
    // Average small patches to allow for differences between Skia and Java2D resampling.
    private fun crop(size: IntSize, source: BufferedImage): BufferedImage {
        val (width, height) = size
        val expected = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val scale = maxOf(width.toDouble() / source.width, height.toDouble() / source.height)
        val w = (source.width * scale).roundToInt()
        val h = (source.height * scale).roundToInt()
        val g = expected.createGraphics()
        try {
            g.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR,
            )
            g.drawImage(source, (width - w) / 2, (height - h) / 2, w, h, null)
        } finally {
            g.dispose()
        }
        return expected
    }

    // Compare adjacent texels across the central artwork, excluding corners and the frame.
    private fun edgeDetail(image: BufferedImage): Double {
        var total = 0L
        var count = 0
        for (y in image.height / 8 until image.height * 7 / 8 step 2) {
            for (x in image.width / 8 until image.width * 7 / 8 step 2) {
                val value = image.getRGB(x, y)
                val next = image.getRGB(x + 1, y + 1)
                for (shift in 0..16 step 8) {
                    total += abs((value shr shift and 255) - (next shr shift and 255))
                    count++
                }
            }
        }
        return total.toDouble() / count
    }

    private fun coverError(
        frame: BufferedImage,
        art: SemanticsNode,
        expected: BufferedImage,
        blurredBottom: Boolean = false,
    ): Double {
        val visible = art.boundsInRoot
        check(visible.width >= 24 && visible.height >= 24) { "可见封面区域过小 $visible" }
        val origin = art.positionInRoot
        fun patch(img: BufferedImage, x: Int, y: Int, shift: Int): Int {
            var sum = 0
            for (dy in -2..2) for (dx in -2..2) sum += img.getRGB(x + dx, y + dy) shr shift and 255
            return sum / 25
        }
        var error = 0
        for (row in 1..9) for (col in 1..9) for (shift in listOf(0, 8, 16)) {
            val x = (visible.left + visible.width * (.23 + col * .054)).roundToInt()
            val yFraction = if (blurredBottom) .045 + row * .017 else .23 + row * .054
            val y = (visible.top + visible.height * yFraction).roundToInt()
            error +=
                abs(
                    patch(frame, x, y, shift) -
                        patch(expected, x - origin.x.roundToInt(), y - origin.y.roundToInt(), shift)
                )
        }
        return error / (81.0 * 3)
    }
}

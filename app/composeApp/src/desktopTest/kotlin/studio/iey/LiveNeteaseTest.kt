@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.runtime.CompositionLocalProvider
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
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.bindings.DesktopAudioEngine
import studio.iey.bindings.IeyCore
import studio.iey.bindings.PlaybackState
import studio.iey.data.*
import studio.iey.feature.sleeve
import studio.iey.navigation.*
import studio.iey.theme.ambientScheme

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
                val player = PlayerState(root = Tab.Profile, repository = repo, audio = audio)
                val scene = appScene(player)
                try {
                    scene.awaitFrame { player.verses != null || player.lyricsFailed }
                    val login =
                        scene
                            .findNode {
                                it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text
                                    ->
                                    text.text == "扫码登录网易云"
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
                    // The semantic node enters before the navigation crossfade has finished.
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
                    println("我的 → 扫码登录  已从页面像素解码网易云登录 URL，真实轮询 WaitingScan")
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
                    assertTrue(
                        palette.c0.blue > palette.c0.red && scheme.primary.blue > scheme.primary.red
                    )
                    assertEquals("#90CAF9", scheme.primary.hex())
                    assertEquals("#06243D", scheme.onPrimary.hex())
                    assertEquals("#15578A", day.primary.hex())
                    assertEquals("#FFFFFF", day.onPrimary.hex())
                    for (colors in listOf(scheme, day)) {
                        assertTrue(contrast(colors.onPrimary, colors.primary) >= 7f)
                        assertTrue(contrast(colors.primary, colors.secondaryContainer) >= 4.5f)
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
                        val errors = sources.mapValues { (tag, source) ->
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
                        val settled =
                            matches(dailyButton.left + 11, dailyButton.center.y, scheme.primary) &&
                                matches(
                                    queueButton.center.x - 12,
                                    queueButton.center.y,
                                    scheme.surfaceContainerHigh,
                                ) &&
                                matches(
                                    frame.width / 2f,
                                    frame.height - 5f,
                                    scheme.surfaceContainerLow,
                                ) &&
                                matches(
                                    dailyButton.right + 12,
                                    dailyButton.center.y,
                                    scheme.surface,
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

    private fun appScene(player: PlayerState) =
        ImageComposeScene(
            1440,
            900,
            content = {
                val owner = rememberNavigationEventDispatcherOwner(parent = null)
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                    IeyApp(player)
                }
            },
        )

    private fun ImageComposeScene.cdnCover(tag: String, url: String): BufferedImage {
        val uri = URI(url)
        assertTrue(uri.host.matches(Regex("""p[0-9]+\.music\.126\.net""")), url)
        val connection =
            uri.toURL().openConnection().apply {
                connectTimeout = 10_000
                readTimeout = 15_000
            }
        return connection.getInputStream().use {
            crop(artwork(tag).size, checkNotNull(ImageIO.read(it)))
        }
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
            val yFraction = if (blurredBottom) .12 + row * .044 else .23 + row * .054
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

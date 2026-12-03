@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.navigationevent.*
import androidx.navigationevent.compose.*
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.*
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.test.*
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.navigation.*
import studio.iey.theme.*

internal fun SemanticsNode.subtree(): List<SemanticsNode> =
    listOf(this) + children.flatMap { it.subtree() }

class VisualAcceptanceTest {
    private val directory = File(System.getProperty("iey.qa"))

    private class Gesture(private val edge: Int = NavigationEvent.EDGE_LEFT) : NavigationEventInput() {
        fun start() = dispatchOnBackStarted(NavigationEvent(swipeEdge = edge))

        fun progress(p: Float) =
            dispatchOnBackProgressed(
                NavigationEvent(swipeEdge = edge, progress = p)
            )

        fun finish() = dispatchOnBackCompleted()

        fun cancel() = dispatchOnBackCancelled()
    }

    private fun scene(
        w: Int,
        h: Int,
        gesture: Gesture,
        remoteArtwork: Boolean = false,
        context: CoroutineContext = Dispatchers.Unconfined,
        content: @Composable () -> Unit,
    ) =
        ImageComposeScene(
            w,
            h,
            coroutineContext = context,
            content = {
                val owner = rememberNavigationEventDispatcherOwner(parent = null)
                DisposableEffect(owner) {
                    owner.navigationEventDispatcher.addInput(gesture)
                    onDispose { owner.navigationEventDispatcher.removeInput(gesture) }
                }
                CompositionLocalProvider(
                    LocalRemoteArtwork provides remoteArtwork,
                    LocalDemoArtwork provides true,
                    LocalNavigationEventDispatcherOwner provides owner,
                ) {
                    content()
                }
            },
        )

    private fun frame(
        w: Int,
        h: Int,
        gesture: Gesture = Gesture(),
        afterLayout: ImageComposeScene.() -> Unit = {},
        settleFrames: Int = 2,
        verify: ImageComposeScene.() -> Unit = {},
        content: @Composable () -> Unit,
    ): BufferedImage {
        val scene = scene(w, h, gesture, content = content)
        return AutoCloseable { scene.close() }.use {
            repeat(3) { scene.render(it * 16_666_667L).close() }
            scene.afterLayout()
            repeat(settleFrames - 1) { scene.render((3 + it) * 16_666_667L).close() }
            // Settle both the sleeve theme and any component color animation it starts.
            scene.render((2 + settleFrames) * 16_666_667L + 1_000_000_000L).close()
            scene.render((2 + settleFrames) * 16_666_667L + 2_000_000_000L).use { image ->
                scene.verify()
                image.encodeToData()!!.use { data ->
                    ImageIO.read(ByteArrayInputStream(data.bytes))
                }
            }
        }
    }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> = semanticsOwners.flatMap {
        it.unmergedRootSemanticsNode.subtree()
    }

    private fun ImageComposeScene.tap(description: String) {
        val node =
            nodes().single {
                description in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
        val point = node.boundsInRoot.center
        sendPointerEvent(PointerEventType.Press, point)
        sendPointerEvent(PointerEventType.Release, point)
    }

    private fun ImageComposeScene.hasText(value: String) =
        nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
        }

    private fun page(
        w: Int,
        h: Int,
        dark: Boolean = true,
        p: Float = 0f,
        detail: Boolean = false,
        tab: Tab = Tab.Home,
        trackIndex: Int = 0,
        stageAction: String? = null,
        checkLayout: Boolean = false,
    ): BufferedImage {
        val state = PlayerState(dark, p, tab, initialPositionSeconds = 94)
        if (trackIndex != 0)
            runBlocking {
                state.loadDaily()
                state.play(state.daily[trackIndex], state.daily)
            }
        if (detail) state.open("list/9000")
        val gesture = Gesture()
        var slider: Rect? = null
        var outerLines = emptyList<Rect>()
        val rendered =
            frame(
                w,
                h,
                gesture,
                {
                    if (stageAction != null) {
                        assertFalse(hasText("SQ 无损"))
                        assertFalse(hasText("完整曲目"))
                        tap(stageAction)
                    }
                },
                settleFrames = if (stageAction != null) 32 else 2,
                verify = {
                    if (stageAction == "音频信息") {
                        assertTrue(state.audioInfo)
                        assertTrue(hasText("SQ 无损"))
                        assertTrue(
                            hasText(
                                if (state.stream?.trialRange == null) "完整曲目" else "试听 0:30–1:00"
                            )
                        )
                    }
                    if (stageAction == "点按封面查看歌词") assertTrue(state.lyrics)
                    if (p == 1f && !state.audioInfo) {
                        slider =
                            nodes()
                                .single {
                                    it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) !=
                                        null
                                }
                                .boundsInRoot
                        val stack =
                            nodes().singleOrNull {
                                it.config.getOrNull(SemanticsProperties.TestTag) == "lyric-stack"
                            }
                        if (stack != null) {
                            val viewport = stack.boundsInRoot
                            val lines = stack.subtree().filter {
                                it.config.getOrNull(SemanticsProperties.TestTag)
                                    ?.startsWith("lyric-text-") == true &&
                                    it.boundsInRoot.top > viewport.top + 2 &&
                                    it.boundsInRoot.bottom < viewport.bottom
                            }
                            outerLines = listOfNotNull(lines.firstOrNull(), lines.lastOrNull())
                                .distinct().map { it.boundsInRoot }
                        }
                    }
                    if (checkLayout) {
                        val landscape = w >= 600 && h <= 540 && w >= h * 1.35f
                        verifyPlayerGeometry(horizontalControls = landscape)
                        val tagged =
                            nodes().associateBy { it.config.getOrNull(SemanticsProperties.TestTag) }
                        val cover = tagged.getValue("travel-sleeve").boundsInRoot
                        val artist = tagged.getValue("stage-artist").boundsInRoot
                        if (landscape) {
                            assertTrue(artist.left > cover.right)
                            assertTrue(cover.width >= h * .60f)
                        } else assertTrue(abs(cover.center.x - artist.center.x) < 2f)
                        if (w >= 780 && !landscape) {
                            val lyrics = tagged.getValue("lyric-stack").boundsInRoot
                            val column = (minOf(w, 1120) - 64) / 2f
                            assertEquals(column, lyrics.width, 1f)
                            assertEquals(w / 2f + 32f + column / 2f, lyrics.center.x, 1f)
                            assertEquals(w - lyrics.center.x, cover.center.x, 1f)
                            assertEquals(h / 2f, lyrics.center.y, 1f)
                        }
                        for ((name, expected) in
                            mapOf(
                                "上一首" to 56,
                                "下一首" to 56,
                                "暂停" to 80,
                                "喜欢这首歌" to 48,
                                "音频信息" to 48,
                                (if (!landscape && w >= 780) "全屏歌词" else "切换歌词") to 48,
                                "待播队列" to 48,
                            )) {
                            val bounds =
                                nodes()
                                    .single {
                                        name in
                                            it.config
                                                .getOrNull(SemanticsProperties.ContentDescription)
                                                .orEmpty()
                                    }
                                    .boundsInRoot
                            assertTrue(
                                abs(bounds.width - expected) <= 1f &&
                                    abs(bounds.height - expected) <= 1f,
                                "$name: $bounds",
                            )
                        }
                    }
                    if (p == 0f && tab == Tab.Home && !detail) {
                        val card =
                            nodes().single {
                                it.config.getOrNull(SemanticsProperties.TestTag) == "daily-card-0"
                            }
                        assertEquals(if (w < 600) 168f else 216f, card.boundsInRoot.height)
                        if (w == 390) {
                            val tagged =
                                nodes().associateBy {
                                    it.config.getOrNull(SemanticsProperties.TestTag)
                                }
                            val next = tagged.getValue("daily-card-1")
                            assertEquals(220f, card.boundsInRoot.width, 3f)
                            assertTrue(next.boundsInRoot.width >= card.boundsInRoot.width / 2)
                            val title =
                                next.subtree().single {
                                    it.config
                                        .getOrNull(SemanticsProperties.Text)
                                        ?.singleOrNull()
                                        ?.text == state.daily[1].name
                                }
                            val textLayout = mutableListOf<TextLayoutResult>()
                            assertTrue(
                                title.config[SemanticsActions.GetTextLayoutResult]
                                    .action!!
                                    .invoke(textLayout)
                            )
                            assertFalse(textLayout.single().isLineEllipsized(0))
                            val fm = tagged.getValue("fm-panel").boundsInRoot
                            val liked = tagged.getValue("liked-tile").boundsInRoot
                            assertEquals(64f, fm.height)
                            assertEquals(fm.top, liked.top)
                            assertEquals(fm.bottom, liked.bottom)
                            assertEquals(.58f, fm.width / (fm.width + liked.width), .01f)
                            val recent = tagged.getValue("recent-panel").subtree()
                            for (song in state.recent.take(4)) {
                                val row = recent.single {
                                    it.config.getOrNull(SemanticsProperties.TestTag) ==
                                        "track-row-${song.id}"
                                }
                                assertEquals(56f, row.boundsInRoot.height, "首屏完整曲目 ${song.name}")
                                assertTrue(
                                    row.boundsInRoot.bottom <=
                                        tagged.getValue("player-surface").boundsInRoot.top
                                )
                            }
                        }
                    }
                    if (p == 0f) {
                        val tagged =
                            nodes().associateBy { it.config.getOrNull(SemanticsProperties.TestTag) }
                        val viewport = tagged.getValue("page-viewport").boundsInRoot
                        val dock = tagged.getValue("player-surface").boundsInRoot
                        if (w < 600) {
                            val tabs = tagged.getValue("bottom-tabs").boundsInRoot
                            assertEquals(56f, dock.height)
                            assertEquals(64f, tabs.height)
                            assertEquals(4f, tabs.top - dock.bottom)
                            assertEquals(4f, dock.top - viewport.bottom)
                            assertEquals(8f, dock.left)
                        } else {
                            val canvas = tagged.getValue("content-canvas").boundsInRoot
                            val search = tagged.getValue("search-pill").boundsInRoot
                            assertTrue(search.width in 420f..500f)
                            assertEquals(48f, search.height)
                            assertEquals(62f, tagged.getValue("navigation-rail").boundsInRoot.top)
                            assertEquals(12f, dock.top - viewport.bottom)
                            assertEquals(canvas.center.x, dock.center.x, .5f)
                            assertEquals(12f, canvas.bottom - dock.bottom)
                            assertTrue(
                                canvas.left > 0 &&
                                    dock.left >= canvas.left &&
                                    dock.right <= canvas.right
                            )
                        }
                    }
                    if (detail) {
                        assertTrue(hasText("黄昏公路"))
                        verifyPlaylistColumns()
                    }
                },
            ) {
                IeyApp(state, runClock = false)
            }
        slider?.let { bounds ->
            assertEquals(48f, bounds.height, "进度条触区")
            fun pixel(x: Int, y: Int) = Color(rendered.getRGB(x, y))
            val y = bounds.center.y.toInt()
            val x = (bounds.left + .9f * bounds.width).toInt()
            val trackRatio = contrast(pixel(x, y), pixel(x, y + 6))
            assertTrue(trackRatio >= 3f, "剩余轨道 $trackRatio")
            val ratios = outerLines.map { line ->
                // Solid glyph interiors occupy more than 1% of each line rectangle.
                val top = line.top.toInt()
                val samples =
                    (top until line.bottom.toInt())
                        .flatMap { row ->
                            (line.left.toInt() until line.right.toInt()).map { col ->
                                contrast(pixel(col, row), pixel(col, top - 2))
                            }
                        }
                        .sorted()
                samples[(samples.lastIndex * .99f).toInt()]
            }
            ratios.forEach { assertTrue(it >= 3f, "歌词外行 $it") }
            if (ratios.isNotEmpty())
                println("PNG ${w}x${h} dark=$dark track=$trackRatio outer=$ratios")
        }
        return rendered
    }

    private fun ImageComposeScene.verifyPlaylistColumns(): Int {
        fun labels(text: String) =
            nodes().filter { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
            }
        val title = labels("慢车去北方").single()
        val row =
            generateSequence(title) { it.parent }.first { SemanticsActions.OnClick in it.config }
        val width = row.boundsInRoot.width.toInt()
        val name = title.boundsInRoot
        val artist =
            labels("游牧合成器").map { it.boundsInRoot }.minBy { abs(it.center.y - name.center.y) }
        val time = labels("3:49").single().boundsInRoot
        if (width >= 840) {
            assertEquals(name.center.y, artist.center.y, 1f)
            assertEquals(.49f, name.width / (name.width + artist.width), .002f)
            assertTrue(name.right < artist.left && artist.right < time.left)
            assertEquals(56f, time.width)
        } else {
            assertTrue(artist.top >= name.bottom - 1f)
            assertEquals(name.left, artist.left)
        }
        return width
    }

    @Test
    fun detailBackButtonFollowsTheCanvasCornerOnDesktop() {
        for (width in listOf(1000, 1680)) {
            for ((route, header) in listOf("list/9000" to "playlist-title", "album/6002" to "album-cover", "artist/1" to "artist-header")) {
                val player = PlayerState().apply { open(route) }
                frame(width, 900, verify = {
                    assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == header }, route)
                    val canvas = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "content-canvas" }
                    val back = canvas.subtree().single { "返回" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                    val center = back.boundsInRoot.center
                    assertEquals(28f, center.x - canvas.boundsInRoot.left, .5f, "$route at $width")
                    assertEquals(28f, center.y - canvas.boundsInRoot.top, .5f, "$route at $width")
                }) { IeyApp(player, runClock = false) }
            }
        }
    }

    @Test
    fun playerOpensWithTheCoverAlreadyLoadedByTheDock() {
        val color = 0xffc416e8.toInt()
        val bitmap = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 16) for (x in 0 until 16) bitmap.setRGB(x, y, color)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "png", it) }.toByteArray()
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stage.png") { exchange ->
            requests.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val song = runBlocking { LocalIeyRepository.dailySongs().first() }
            .copy(coverUrl = "http://127.0.0.1:${server.address.port}/stage.png")
        val player = PlayerState(root = Tab.Search).apply { play(song, listOf(song)) }
        val view = scene(1100, 840, Gesture(), remoteArtwork = true) { IeyApp(player, runClock = false) }
        var time = 0L
        fun sample(): Pair<Float, Int> {
            time += 16_666_667L
            return view.render(time).use { frame ->
                val art = view.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "stage-art" }.boundsInWindow
                val pixel = frame.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
                    .getRGB(art.center.x.toInt(), art.center.y.toInt())
                art.width to pixel
            }
        }
        try {
            val deadline = System.nanoTime() + 6_000_000_000L
            while (sample().second != color && System.nanoTime() < deadline) Thread.sleep(20)
            val (small, loaded) = sample()
            assertEquals(color, loaded)
            val dockRequests = requests.get()
            player.expansionTarget = 1f
            repeat(8) {
                repeat(5) { time += 16_666_667L; view.render(time).close() }
                assertEquals(color, sample().second)
            }
            assertTrue(sample().first > small * 4)
            assertEquals(dockRequests, requests.get())
        } finally { view.close(); server.stop(0) }
    }

    @Test
    fun songMenuLoadsEachArtistsOwnPortrait() {
        val refs = listOf(ArtistRef(101uL, "歌手 A"), ArtistRef(102uL, "歌手 B"))
        val song = TrackSummary(1uL, "合唱", refs.map { it.name }, "", 2000, artistRefs = refs)
        val requests = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val image = javaClass.getResourceAsStream("/covers/divider.jpg")!!.use { it.readBytes() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.add(exchange.requestURI.path)
            exchange.responseHeaders.add("Content-Type", "image/jpeg")
            exchange.sendResponseHeaders(200, image.size.toLong())
            exchange.responseBody.use { it.write(image) }
        }
        server.start()
        val player = PlayerState(repository = object : IeyRepository by LocalIeyRepository {
            override suspend fun artistTopSongs(id: ULong) = CatalogDetail(CatalogEntry(id, "歌手", null),
                emptyList(), portraitUrl = "http://127.0.0.1:${server.address.port}/$id.jpg")
        })
        val view = scene(800, 650, Gesture(), remoteArtwork = true) {
            SongActions(player, song) { open -> SongActionButton(song, open) }
        }
        try {
            fun settle() = repeat(4) { view.render(System.nanoTime()).close() }
            fun click(node: SemanticsNode) {
                val action = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
                assertTrue(action.config[SemanticsActions.OnClick].action!!.invoke())
                settle()
            }
            fun label(name: String) = view.nodes().first {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { line -> line.text == name }
            }
            settle()
            click(view.nodes().first { "合唱的更多操作" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
            assertTrue(requests.isEmpty())
            click(label("查看歌手"))
            val deadline = System.nanoTime() + 5_000_000_000L
            while (requests.size < 2 && System.nanoTime() < deadline) { settle(); Thread.sleep(15) }
            assertEquals(setOf("/101.jpg", "/102.jpg"), requests.toSet())
            click(label("歌手 B"))
            assertEquals("artist/102", player.stack.last())
        } finally { view.close(); server.stop(0) }
    }

    @Test
    fun collectionTitlesSitToTheRightOfTheirCovers() {
        for (width in listOf(390, 700, 1440)) {
            for ((route, kind) in listOf("list/9000" to "playlist", "album/6002" to "album")) {
                val player = PlayerState().apply { open(route) }
                frame(width, 900, verify = {
                    fun bounds(tag: String) = nodes().single {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "$kind-$tag"
                    }.boundsInRoot
                    val cover = bounds("cover")
                    val title = bounds("title")
                    assertEquals(cover.width, cover.height, 1f)
                    assertTrue(cover.right < title.left && title.width > 0, "$route at $width")
                }) { IeyApp(player, runClock = false) }
            }
        }
    }

    @Test
    fun artistPhotoSeedProducesTheFidelityPlayButton() {
        val blue = Color(0xff467eb7)
        fun seed(color: Color) = extractArtworkSeed(androidx.compose.ui.graphics.painter.ColorPainter(color))
        assertEquals(blue, seed(blue))
        assertNull(seed(Color.Transparent))
        val night = artistPhotoColors(blue, dark = true)
        assertEquals(Color(0xfff5bd5b), night.action)
        assertEquals(Color(0xff422c00), night.onAction)
        val day = artistPhotoColors(blue, dark = false)
        for (palette in listOf(day, night)) assertTrue(contrast(palette.onAction, palette.action) >= 4.5f)
        assertNotEquals(day.panel, night.panel)
        assertNotEquals(night.action, artistPhotoColors(Color.Red, dark = true).action)
    }

    @Test
    fun playlistColumnBreakpointUsesTheTrackArea() {
        fun measuredWidth(window: Int): Int {
            val player = PlayerState().apply { open("list/9000") }
            var width = 0
            frame(window, 900, verify = { width = verifyPlaylistColumns() }) {
                IeyApp(player, runClock = false)
            }
            return width
        }
        val chrome = 1000 - measuredWidth(1000)
        for (available in listOf(839, 840)) assertEquals(
            available,
            measuredWidth(available + chrome),
        )
    }

    @Test
    fun playlistHeaderFindsLaterTracksAndResumesWithoutRestarting() = runBlocking {
        val daily = runBlocking { LocalIeyRepository.dailySongs() }
        val current = daily.first()
        val first = daily[1]
        val tracks = listOf(first) + List(49) { first.copy(id = (12000 + it).toULong()) } + current
        val offsets = mutableListOf<Int>()
        val repo =
            object : IeyRepository by LocalIeyRepository {
                override suspend fun streamInfo(id: ULong, quality: Quality) =
                    LocalIeyRepository.streamInfo(first.id, quality).copy(songId = id)

                override suspend fun playlistDetail(
                    id: ULong,
                    offset: Int,
                    limit: Int,
                ): PlaylistDetail {
                    val info = PlaylistSummary(id, "分页歌单", tracks.size.toLong())
                    offsets += offset
                    return PlaylistDetail(
                        info,
                        null,
                        tracks.size,
                        offset,
                        tracks.drop(offset).take(limit),
                        trackIds = if (offset == 0) tracks.mapTo(mutableSetOf()) { it.id } else null,
                    )
                }
            }
        val state =
            PlayerState(repository = repo, initialPositionSeconds = 94).apply { open("list/9000") }
        // Keep palette completions for the 50 visible tracks on the rendering thread.
        val scene =
            scene(1440, 900, Gesture(), context = coroutineContext) {
                IeyApp(state, runClock = false)
            }
        var time = 0L
        suspend fun advance() =
            repeat(6) {
                yield()
                time += 16_666_667L
                scene.render(time).close()
            }
        try {
            advance()
            assertEquals(listOf(0), offsets, "显示稍后页中歌曲的播放状态无需逐页请求详情")
            scene.tap("暂停歌单")
            advance()
            assertFalse(state.playing)
            scene.tap("播放歌单")
            advance()
            assertTrue(state.playing)
            assertEquals(current.id, state.track?.id)
            assertEquals(94, state.seconds)
            assertEquals(daily, state.upcoming)
            state.play(daily[4], daily)
            advance()
            scene.tap("播放歌单")
            advance()
            assertEquals(first.id, state.track?.id)
            assertEquals(tracks, state.upcoming)
            state.expansionTarget = 0f
            repeat(6) { advance() }
            scene.tap("随机播放")
            advance()
            assertEquals("playlist/9000", state.queueSource)
            assertEquals(PlaybackMode.Shuffle, state.playbackMode)
            assertEquals(tracks.map { it.id }.toSet(), state.upcoming.map { it.id }.toSet())
            assertEquals(tracks.size, state.upcoming.size)
            assertTrue(state.playing)
        } finally {
            scene.close()
        }
    }

    @Test
    fun transportShrinksWhileHeldAndReboundsOnRelease() {
        var clicks = 0
        val scene =
            scene(100, 100, Gesture()) {
                IeyTheme(Sleeve(6000uL, null).palette, true) {
                    Box(
                        Modifier.fillMaxSize().background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        Transport(false, 0f, { 0f }, 80.dp) { clicks++ }
                    }
                }
            }
        var time = 0L
        fun advance() =
            repeat(40) {
                time += 16_666_667L
                scene.render(time).close()
            }
        fun visibleWidth() =
            scene.render(time).use { frame ->
                val image =
                    frame.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
                (0 until 100).count { x -> (image.getRGB(x, 50) and 0xffffff) != 0 }
            }
        try {
            advance()
            assertEquals(80, visibleWidth())
            scene.sendPointerEvent(PointerEventType.Press, Offset(50f, 50f))
            advance()
            assertEquals(76, visibleWidth())
            assertEquals(0, clicks)
            scene.sendPointerEvent(PointerEventType.Release, Offset(50f, 50f))
            advance()
            assertEquals(80, visibleWidth())
            assertEquals(1, clicks)
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.verifyPlayerGeometry(horizontalControls: Boolean = false) {
        val tagged = nodes().associateBy { it.config.getOrNull(SemanticsProperties.TestTag) }
        val cover = tagged.getValue("travel-sleeve").boundsInRoot
        val dockTitle = tagged["dock-title"]?.boundsInRoot
        val title = tagged["stage-title"]?.boundsInRoot
        assertFalse(dockTitle != null && title != null)
        if (dockTitle != null) assertTrue(dockTitle.left >= cover.right)
        if (title != null) {
            if (horizontalControls) assertTrue(title.left > cover.right, "title=$title cover=$cover")
            else {
                assertTrue(title.top >= cover.bottom)
                assertTrue(abs(title.center.x - cover.center.x) < 2f, "title=$title cover=$cover")
            }
        }
    }

    private fun playerMotionStrips() {
        val state = PlayerState(initialPositionSeconds = 94)
        val gesture = Gesture()
        val scene = scene(390, 844, gesture) { IeyApp(state, runClock = false) }
        var time = 0L
        fun advance(count: Int = 1) {
            repeat(count) {
                time += 8_333_333L
                scene.render(time).close()
            }
        }
        fun capture(): BufferedImage {
            scene.verifyPlayerGeometry()
            return scene.render(time).use { image ->
                image.encodeToData()!!.use { data ->
                    ImageIO.read(ByteArrayInputStream(data.bytes))
                }
            }
        }
        fun height() =
            scene
                .nodes()
                .single { it.config.getOrNull(SemanticsProperties.TestTag) == "player-surface" }
                .boundsInRoot
                .height
        try {
            advance(4)
            val expand = mutableListOf(capture())
            val startHeight = height()
            val point =
                scene
                    .nodes()
                    .single { it.config.getOrNull(SemanticsProperties.TestTag) == "dock-title" }
                    .boundsInRoot
                    .center
            scene.sendPointerEvent(PointerEventType.Press, point)
            scene.sendPointerEvent(PointerEventType.Release, point)
            val targets = listOf(.25f, .5f, .75f, 1f)
            var sample = 0
            for (frame in 1..160) {
                advance()
                scene.verifyPlayerGeometry()
                if ((height() - startHeight) / (844f - startHeight) >= targets[sample]) {
                    expand += capture()
                    if (++sample == targets.size) break
                }
            }
            assertEquals(5, expand.size)
            assertEquals(1f, state.expansionTarget)
            save("filmstrip_now_playing_expand", strip(expand))
            advance(48)
            val back = mutableListOf(capture())
            gesture.start()
            for (progress in listOf(.33f, .67f, 1f)) {
                gesture.progress(progress)
                advance(2)
                back += capture()
            }
            gesture.finish()
            advance(120)
            assertEquals(0f, state.expansionTarget)
            assertEquals(startHeight, height())
            back += capture()
            save("filmstrip_predictive_back", strip(back))
        } finally {
            scene.close()
        }
    }

    private fun save(name: String, img: BufferedImage) {
        directory.mkdirs()
        check(ImageIO.write(img, "png", File(directory, "$name.png")))
    }

    @Test
    fun dockGivesTitlesAndSeekingRoomAtIntermediateWidths() {
        for (width in listOf(390, 700, 1440)) {
            val state = PlayerState()
            frame(width, 850, verify = {
                fun tag(id: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                val title = assertNotNull(tag("dock-title")).boundsInRoot
                assertTrue(title.width >= 200f, "歌名宽度 $width = ${title.width}")
                if (width >= 600) {
                    val seek = assertNotNull(tag("dock-seek"))
                    assertTrue(seek.boundsInRoot.width >= 130f, "进度条宽度 $width = ${seek.boundsInRoot.width}")
                    assertEquals(48f, seek.boundsInRoot.height)
                    assertTrue(seek.config[SemanticsActions.SetProgress].action!!.invoke(.4f))
                    assertEquals((state.track!!.durationMs * .4f).toLong(), state.positionMs)
                    assertEquals(0f, state.expansionTarget)
                }
            }) { IeyApp(state, runClock = false) }
        }
    }

    @Test
    fun pageMotionTracksNavigationDirectionAndBothGestureEdges() {
        for (edge in listOf(NavigationEvent.EDGE_LEFT, NavigationEvent.EDGE_RIGHT)) {
            val state = PlayerState()
            val back = Gesture(edge)
            val surface = scene(390, 844, back) { IeyApp(state, runClock = false) }
            AutoCloseable { surface.close() }.use {
                var nanos = 0L
                fun advance(count: Int = 1) = repeat(count) {
                    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    nanos += 16_666_667L
                    surface.render(nanos).close()
                }
                fun x(route: String) = surface.nodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "route-$route"
                }?.positionInRoot?.x
                fun during(route: String, action: () -> Unit): List<Float> {
                    action()
                    return (1..24).mapNotNull { advance(); x(route) }
                }
                advance(30)
                val forward = during("Library") { state.selectTab(Tab.Library) }
                assertTrue(forward.max() > 4 && forward.last() == 0f, "切到右侧栏目 $forward")
                val reverse = during("Home") { state.selectTab(Tab.Home) }
                assertTrue(reverse.min() < -4 && reverse.last() == 0f, "切回左侧栏目 $reverse")
                val detail = during("daily") { state.open("daily") }
                assertTrue(detail.max() > forward.max() && detail.last() == 0f, "详情进入 $detail")
                advance(30)
                back.start()
                back.progress(.6f)
                advance(3)
                val outgoing = assertNotNull(x("daily"))
                if (edge == NavigationEvent.EDGE_LEFT) assertTrue(outgoing > 5, "左边缘 $outgoing")
                else assertTrue(outgoing < -5, "右边缘 $outgoing")
                back.cancel()
                advance(60)
                assertEquals(listOf("Home", "daily"), state.stack)
                assertEquals(0f, x("daily"))
                val pop = during("Home") { state.pop() }
                assertTrue(pop.min() < -2 && pop.last() == 0f, "详情返回 $pop")
                state.reduced = true
                advance(3)
                val reduced = during("daily") { state.open("daily") }
                assertTrue(reduced.isNotEmpty() && reduced.all { it == 0f }, "减弱动态效果 edge=$edge reduced=${state.reduced} stack=${state.stack} offsets=$reduced")
            }
        }
    }

    @Test
    fun reducedMotionSettlesPlayerImmediatelyAndKeepsInteractiveBack() {
        val state = PlayerState()
        val gesture = Gesture()
        val scene = scene(390, 844, gesture) { IeyApp(state, runClock = false) }
        var nanos = 0L
        fun advance(frames: Int) = repeat(frames) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            nanos += 16_666_667L
            scene.render(nanos).close()
        }
        fun height() = scene.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "player-surface"
        }.boundsInRoot.height
        AutoCloseable { scene.close() }.use {
            advance(6)
            val dockHeight = height()
            state.expansionTarget = 1f
            advance(3)
            assertTrue(height() > dockHeight && height() < 844f, "默认播放器应呈现弹簧展开的中间帧")
            state.reduced = true
            advance(3)
            assertEquals(844f, height())
            gesture.start()
            gesture.progress(.65f)
            advance(2)
            assertTrue(height() in (dockHeight + 1f)..843f)
            gesture.progress(.25f)
            advance(2)
            val returning = height()
            gesture.cancel()
            advance(3)
            assertTrue(returning < height())
            assertEquals(844f, height())
            state.expansionTarget = 0f
            advance(3)
            assertEquals(dockHeight, height())
            state.expansionTarget = 1f
            advance(3)
            assertEquals(844f, height())
        }
    }

    @Test
    fun compactDockFollowsPageScrollAndReturnsFromStageToBothShapes() {
        val state = PlayerState(initialPositionSeconds = 94)
        val back = Gesture()
        val scene = scene(390, 844, back) { IeyApp(state, runClock = false) }
        var time = 0L
        fun advance(frames: Int = 1) {
            repeat(frames) {
                time += 16_666_667L
                scene.render(time).close()
            }
        }
        fun settle() {
            advance(3)
            time += 1_000_000_000L
            advance(2)
        }
        fun tag(name: String) =
            scene.nodes().firstOrNull {
                it.config.getOrNull(SemanticsProperties.TestTag) == name
            }
        fun dock() = checkNotNull(tag("player-surface")).boundsInRoot
        fun touch(event: PointerEventType, point: Offset) =
            scene.sendPointerEvent(
                event,
                point,
                timeMillis = time / 1_000_000L,
                type = PointerType.Touch,
            )
        fun tap(point: Offset) {
            touch(PointerEventType.Press, point)
            advance()
            touch(PointerEventType.Release, point)
            settle()
        }
        fun drag(start: Offset, delta: Offset, onFrame: () -> Unit = {}) {
            touch(PointerEventType.Press, start)
            repeat(12) {
                advance()
                onFrame()
                touch(PointerEventType.Move, start + delta * ((it + 1) / 12f))
            }
            // Release from rest so the measured viewport reflects the finger travel.
            advance(8)
            touch(PointerEventType.Release, start + delta)
            settle()
        }
        fun checkStageReturn(origin: Rect) {
            assertEquals(1f, state.expansionTarget)
            assertEquals(844f, dock().height)
            back.start()
            back.progress(.65f)
            advance(3)
            assertTrue(dock().height in (origin.height + 1f)..843f)
            back.cancel()
            settle()
            assertEquals(844f, dock().height)
            back.start()
            back.progress(.8f)
            advance(3)
            back.finish()
            settle()
            assertEquals(0f, state.expansionTarget)
            assertEquals(origin, dock())
        }
        try {
            advance(12)
            val open = dock()
            val listPoint = Offset(170f, 520f)
            touch(PointerEventType.Press, listPoint)
            advance()
            touch(PointerEventType.Move, listPoint - Offset(0f, 40f))
            advance(2)
            val mid = dock()
            assertTrue(mid.bottom > open.bottom && mid.bottom < 836f, "底栏随指滑动 $mid")
            touch(PointerEventType.Move, listPoint - Offset(0f, 22f))
            advance(2)
            assertTrue(dock().bottom < mid.bottom, "同一手势中反向滑动立即带回底栏")
            advance(8)
            touch(PointerEventType.Release, listPoint - Offset(0f, 22f))
            settle()
            assertEquals(open, dock())
            // A below-slop gesture targets the list gutter, where a deliberate hold has no song action.
            drag(Offset(8f, listPoint.y), Offset(0f, -18f))
            assertEquals(open, dock())
            assertNull(tag("song-actions"), "纵向拖动不应触发歌曲操作")
            for (collapsed in listOf(false, true)) {
                if (collapsed) {
                    val positions = mutableListOf<Float>()
                    drag(listPoint, Offset(0f, -144f)) { positions += dock().left }
                    assertTrue(positions.any { it > open.left && it < 16f })
                }
                val origin = dock()
                if (collapsed) {
                    assertNull(tag("bottom-tabs"))
                    assertEquals(Rect(16f, 780f, 374f, 836f), origin)
                    val wave = checkNotNull(tag("mini-wave")).boundsInRoot
                    assertTrue(wave.width > 140f && wave.bottom < origin.bottom)
                    assertTrue(
                        tag("home-scroll")!!
                            .config[SemanticsProperties.VerticalScrollAxisRange]
                            .value() > 48f
                    )
                    scene.render(time).use { image ->
                        image.encodeToData()!!.use { data ->
                            save(
                                "compact_dark_home_scrolled",
                                ImageIO.read(ByteArrayInputStream(data.bytes)),
                            )
                        }
                    }
                } else assertNotNull(tag("bottom-tabs"))
                tap(checkNotNull(tag("dock-title")).boundsInRoot.center)
                checkStageReturn(origin)
                drag(origin.center, Offset(0f, -510f))
                checkStageReturn(origin)
            }
            drag(listPoint, Offset(0f, 70f))
            assertNotNull(tag("bottom-tabs"))
            assertEquals(open, dock())
            val row = state.recent[2]
            tap(checkNotNull(tag("track-row-${row.id}")).boundsInRoot.center)
            assertEquals("recent", state.queueSource)
            assertEquals(row.id, state.track?.id)
            tap(checkNotNull(tag("liked-tile")).boundsInRoot.center)
            assertEquals("liked", state.stack.last())
            back.finish()
            settle()
            drag(listPoint, Offset(0f, 190f))
            val first = checkNotNull(tag("daily-card-0")).boundsInRoot
            drag(first.center, Offset(-150f, 0f))
            assertEquals(open, dock(), "横向翻动轮播时底栏应保持展开")
            val title =
                scene.nodes().single {
                    it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == "今日推荐"
                }
            tap(title.boundsInRoot.center)
            assertEquals("daily", state.stack.last())
            val deadline = System.nanoTime() + 3_000_000_000L
            while (tag("daily-card-0") != null && System.nanoTime() < deadline) {
                Thread.sleep(10)
                settle()
            }
            assertNull(tag("daily-card-0"), "等待首页退出再操作歌单")
            drag(listPoint, Offset(0f, -180f))
            assertNull(tag("bottom-tabs"), "曲目列表也应驱动收折")
            back.finish()
            settle()
            assertEquals(open, dock())
        } finally {
            scene.close()
        }
    }

    private fun strip(frames: List<BufferedImage>): BufferedImage {
        val row =
            BufferedImage(
                frames.sumOf { it.width },
                frames.first().height,
                BufferedImage.TYPE_INT_RGB,
            )
        val g = row.createGraphics()
        try {
            var x = 0
            frames.forEach {
                g.drawImage(it, x, 0, null)
                x += it.width
            }
        } finally {
            g.dispose()
        }
        return row
    }

    @Test
    fun dailyLoadingReservesCarouselSpaceAndKeepsContentOnRefresh() {
        var pending = CompletableDeferred<List<TrackSummary>>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun dailySongs() = pending.await()
        }
        val player = PlayerState(repository = repo)
        val view = scene(839, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun draw() = repeat(6) { time += 16_666_667L; view.render(time).close() }
        fun loading() = view.nodes().firstOrNull {
            "正在加载曲目" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }
        fun firstCover() = view.nodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == "daily-card-0"
        }
        try {
            draw()
            val reserved = assertNotNull(loading()).boundsInRoot
            assertFalse(view.hasText("暂无推荐曲目"))
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("home-loading-carousel", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            pending.complete(runBlocking { LocalIeyRepository.dailySongs() })
            draw()
            assertNull(loading())
            assertEquals(reserved.height, assertNotNull(firstCover()).boundsInRoot.height, 1f)
            pending = CompletableDeferred()
            player.retry++
            draw()
            assertNotNull(firstCover())
            assertNull(loading())
            pending.complete(emptyList())
            draw()
            assertTrue(view.hasText("暂无推荐曲目"))
            assertNull(firstCover())
        } finally { view.close() }
    }

    @Test
    fun listenerLikesWaitForLibraryBeforeShowingAnEmptyCollection() {
        val lists = CompletableDeferred<List<PlaylistSummary>>()
        val result = CompletableDeferred<LikedSongs>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun userPlaylists() = lists.await()
            override suspend fun likedSongs(playlists: List<PlaylistSummary>) = result.await()
        }
        val player = PlayerState(repository = repo, root = Tab.Profile)
        val view = scene(840, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun draw() = repeat(5) { time += 16_666_667L; view.render(time).close() }
        fun panel() = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "listener-liked-panel" }
        fun waiting() = panel().subtree().any {
            it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate
        }
        try {
            draw()
            val toggle = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "listener-likes" }
            check(toggle.config[SemanticsActions.OnClick].action!!.invoke())
            draw()
            assertTrue(waiting())
            assertFalse(view.hasText("还没有喜欢的音乐"))
            lists.complete(emptyList())
            draw()
            assertTrue(waiting())
            result.complete(LikedSongs(emptySet(), emptyList()))
            draw()
            assertFalse(waiting())
            assertTrue(view.hasText("还没有喜欢的音乐"))
        } finally { view.close() }
    }

    @Test
    fun listenerCardsExpandInPlaceAndOpenTheirFullPages() {
        val player = PlayerState(root = Tab.Profile)
        val view = scene(840, 900, Gesture()) { IeyApp(player, runClock = false) }
        try {
            fun settle() = repeat(5) { view.render(System.nanoTime()).close() }
            fun snapshot(name: String) {
                view.render(System.nanoTime()).use { image ->
                    image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
                }
            }
            fun tag(id: String) = view.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
            fun press(id: String) {
                check(assertNotNull(tag(id)).config[SemanticsActions.OnClick].action!!.invoke())
                settle()
            }
            settle()
            press("listener-likes")
            assertNotNull(tag("listener-liked-panel"))
            assertNotNull(tag("track-row-${player.favorites.first().id}"))
            snapshot("listener-expanded-liked")
            press("listener-stats")
            assertNull(tag("listener-liked-panel"))
            assertNotNull(tag("stats-week-range"))
            snapshot("listener-expanded-stats")
            press("listener-stats")
            assertNull(tag("listener-stats-panel"))
            press("listener-likes")
            press("listener-all-liked")
            assertEquals("liked", player.stack.last())
        } finally { view.close() }
    }

    @Test
    fun screenshots() {
        for ((name, dimensions) in
            listOf(
                "compact" to (390 to 844),
                "expanded" to (1440 to 900),
                "medium_839" to (839 to 900),
            )) {
            for (dark in listOf(true, false)) {
                val base = name + "_" + if (dark) "dark" else "light"
                val (w, h) = dimensions
                for (tab in Tab.entries) save(
                    base + "_" + tab.name.lowercase(),
                    page(w, h, dark, tab = tab),
                )
                save(base + "_now_playing", page(w, h, dark, 1f, checkLayout = true))
                save(base + "_playlist", page(w, h, dark, detail = true))
            }
        }
        save("medium_dark_home", page(840, 900))
        save("compact_dark_now_playing_info", page(390, 844, p = 1f, stageAction = "音频信息"))
        save(
            "compact_light_now_playing_lyrics",
            page(390, 844, dark = false, p = 1f, stageAction = "点按封面查看歌词"),
        )
        save("expanded_dark_home_pelagic", page(1440, 900, dark = true, trackIndex = 1))
        save("compact_light_home_bloom", page(390, 844, dark = false, trackIndex = 2))
        save(
            "landscape_light_now_playing",
            page(844, 390, dark = false, p = 1f, checkLayout = true),
        )
        save(
            "expanded_dark_now_playing_info",
            page(1440, 900, p = 1f, trackIndex = 5, stageAction = "音频信息"),
        )
        val progress = listOf(0f, 1f / 3, 2f / 3, 1f)
        playerMotionStrips()
        save(
            "filmstrip_play_button_morph",
            strip(
                progress.map { value ->
                    frame(240, 180) {
                        IeyTheme(Sleeve(6000uL, null).palette, true) {
                            Column(
                                Modifier.fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                Transport(value > .5f, value, { value * 2 }, 80.dp) {}
                                Wave({ .69f }, value, { value * 2 }, Modifier.fillMaxWidth()) {}
                            }
                        }
                    }
                }
            ),
        )
    }

    @Test
    fun discoveryRendersPublishedSleevesThroughCoil() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/covers/") { exchange ->
            val path = exchange.requestURI.path.replace("-600.jpg", ".jpg")
            val source = javaClass.getResourceAsStream(path)
            if (source == null) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            } else {
                val bytes = source.use { it.readBytes() }
                exchange.responseHeaders.add("Content-Type", "image/jpeg")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        fun replay(url: String?) = url?.let {
            "http://127.0.0.1:${server.address.port}/covers/${it.substringAfterLast('/')}"
        }
        val repo =
            object : IeyRepository by LocalIeyRepository {
                override suspend fun dailySongs() =
                    LocalIeyRepository.dailySongs()
                        .sortedBy { it.coverUrl == null }
                        .map { it.copy(coverUrl = replay(it.coverUrl)) }

                override suspend fun personalizedPlaylists(limit: Int) =
                    LocalIeyRepository.personalizedPlaylists(limit).sortedBy { it.coverUrl == null }.map {
                        it.copy(coverUrl = replay(it.coverUrl))
                    }
            }
        val reference = javaClass.getResourceAsStream("/covers/divider.jpg")!!.use(ImageIO::read)
        try {
            for ((width, height, name) in
                listOf(
                    Triple(390, 844, "compact_light_home_coil"),
                    Triple(1440, 900, "expanded_dark_home_coil"),
                )) {
                val state =
                    PlayerState(
                        darkMode = width > 390,
                        root = Tab.Discover,
                        repository = repo,
                        initialPositionSeconds = 94,
                    )
                val scene =
                    scene(width, height, Gesture(), remoteArtwork = true, context = coroutineContext.minusKey(kotlinx.coroutines.Job)) {
                        IeyApp(state, runClock = false)
                    }
                AutoCloseable { scene.close() }.use {
                    repeat(5) { yield(); scene.render(System.nanoTime()).close() }
                    val leadCover =
                        scene
                            .nodes()
                            .single {
                                it.config.getOrNull(SemanticsProperties.TestTag) ==
                                    "playlist-art-9007"
                            }
                    val frame = Rect(leadCover.positionInRoot, leadCover.size.toSize())
                    val startTime = System.nanoTime()
                    if (width < 600) assertEquals(frame.width, frame.height, 1f, "Mobile shelves show the full square sleeve")
                    else assertTrue(frame.width > frame.height, "Desktop recommendations use landscape artwork")
                    var matches = false
                    while (!matches && System.nanoTime() - startTime < 8_000_000_000L) {
                        kotlinx.coroutines.delay(35)
                        val capture =
                            scene.render(System.nanoTime()).use { image ->
                                image.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
                            }
                        val scale = maxOf(frame.width / reference.width, frame.height / reference.height)
                        var error = 0
                        for (dx in -2..2) for (dy in -2..2) {
                            // Compare the unshaded top of the lead photograph in the carousel.
                            val offsetX = frame.width * dx / 9f
                            val offsetY = frame.height * (-.34f + dy * .035f)
                            val actual = capture.getRGB((frame.center.x + offsetX).toInt(), (frame.center.y + offsetY).toInt())
                            val expected = reference.getRGB(
                                (reference.width / 2 + offsetX / scale).toInt(),
                                (reference.height / 2 + offsetY / scale).toInt(),
                            )
                            for (shift in listOf(0, 8, 16)) error +=
                                abs((actual shr shift and 255) - (expected shr shift and 255))
                        }
                        matches = error < 75 * 17
                        if (matches) {
                            state.selectTab(Tab.Home)
                            val heroCover =
                                javaClass
                                    .getResourceAsStream("/covers/cylinders.jpg")!!
                                    .use(ImageIO::read)
                            val deadline = System.nanoTime() + 8_000_000_000L
                            var loaded = false
                            while (!loaded && System.nanoTime() < deadline) {
                                kotlinx.coroutines.delay(32)
                                val home =
                                    scene.render(System.nanoTime()).use { image ->
                                        image.encodeToData()!!.use {
                                            ImageIO.read(ByteArrayInputStream(it.bytes))
                                        }
                                    }
                                val art =
                                    scene
                                        .nodes()
                                        .singleOrNull {
                                            it.config.getOrNull(SemanticsProperties.TestTag) ==
                                                "hero-cover-0"
                                        }
                                        ?.boundsInRoot ?: continue
                                if (art.width < 80f) continue
                                val scale =
                                    maxOf(
                                        art.width / heroCover.width,
                                        art.height / heroCover.height,
                                    )
                                val error =
                                    (-2..2).sumOf { i ->
                                        (-2..2).sumOf { j ->
                                            val x = art.width * i / 13f
                                            // Compare the original JPEG within the untreated top of the sleeve.
                                            val y = art.height * (j * .035f - .37f)
                                            val actual =
                                                home.getRGB(
                                                    (art.center.x + x).toInt(),
                                                    (art.center.y + y).toInt(),
                                                )
                                            val expected =
                                                heroCover.getRGB(
                                                    (heroCover.width / 2 + x / scale).toInt(),
                                                    (heroCover.height / 2 + y / scale).toInt(),
                                                )
                                            listOf(0, 8, 16).sumOf { shift ->
                                                abs(
                                                    (actual shr shift and 255) -
                                                        (expected shr shift and 255)
                                                )
                                            }
                                        }
                                    }
                                loaded = error < 75 * 16
                                if (loaded) save(name, home)
                            }
                            assertTrue(loaded, "主封面应匹配 Cylinders 原图")
                        }
                    }
                    assertTrue(
                        matches,
                        "The rendered playlist cover must match the album JPEG: $name",
                    )
                }
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun returnPriorityAndCancellation() {
        val gesture = Gesture()
        val state = PlayerState(expanded = 1f)
        state.open("list/9000")
        state.queue = true
        var fallback = 0
        val dispatcher = NavigationEventDispatcher(onBackCompletedFallback = { fallback++ })
        val owner =
            object : NavigationEventDispatcherOwner {
                override val navigationEventDispatcher = dispatcher
            }
        dispatcher.addInput(gesture)
        val scene =
            ImageComposeScene(
                390,
                844,
                content = {
                    CompositionLocalProvider(
                        LocalRemoteArtwork provides false,
                        LocalNavigationEventDispatcherOwner provides owner,
                    ) {
                        IeyApp(state, runClock = false)
                    }
                },
            )
        var time = 0L
        fun advance(frames: Int = 3) {
            repeat(frames) {
                time += 16_666_667L
                scene.render(time).close()
            }
        }
        try {
            advance()
            gesture.start()
            gesture.progress(.6f)
            advance()
            gesture.cancel()
            advance()
            assertTrue(state.queue)
            gesture.finish()
            advance()
            assertFalse(state.queue)
            assertEquals(1f, state.expansionTarget)
            advance(45)
            scene.tap("音频信息")
            advance(30)
            assertTrue(state.audioInfo)
            gesture.start()
            gesture.progress(.7f)
            advance()
            gesture.cancel()
            advance(30)
            assertTrue(state.audioInfo)
            gesture.finish()
            advance(30)
            assertFalse(state.audioInfo)
            assertEquals(1f, state.expansionTarget)
            gesture.start()
            gesture.progress(.7f)
            advance()
            gesture.cancel()
            advance(45)
            assertEquals(1f, state.expansionTarget)
            gesture.start()
            gesture.progress(.8f)
            advance()
            gesture.finish()
            advance(45)
            assertEquals(0f, state.expansionTarget)
            assertEquals(2, state.stack.size)
            gesture.start()
            gesture.progress(.5f)
            advance()
            gesture.cancel()
            advance(45)
            assertEquals(2, state.stack.size)
            gesture.finish()
            advance(45)
            assertEquals(1, state.stack.size)
            gesture.finish()
            assertEquals(1, fallback)
        } finally {
            scene.close()
            dispatcher.dispose()
        }
    }

    @Test
    fun revisitEarlierListeningWeeksAndKeepTheirWeekdaysSeparate() {
        val preferences = java.util.prefs.Preferences.userRoot().node("studio/iey/test/" + java.util.UUID.randomUUID())
        try {
            val store = DesktopListeningTime(preferences)
            val date = today()
            val monday = date.minus(date.dayOfWeek.ordinal, DateTimeUnit.DAY)
            val previous = monday.minus(7, DateTimeUnit.DAY)
            val oldest = previous.minus(7, DateTimeUnit.DAY)
            preferences.put("MONDAY", "$oldest/180")
            store.save(previous, 320)
            store.save(monday, 40)
            store.save(monday, 48)
            val reopened = DesktopListeningTime(preferences)
            assertEquals(oldest, reopened.firstRecordedDay())
            assertEquals(listOf(180L, 320L, 48L), listOf(oldest, previous, monday).map(reopened::seconds))
            assertEquals(0L, reopened.seconds(oldest.minus(7, DateTimeUnit.DAY)))
            val state = PlayerState(listeningTime = reopened)
            state.open("stats")
            val surface = scene(390, 844, Gesture()) { IeyApp(state, runClock = false) }
            AutoCloseable { surface.close() }.use {
                var time = 0L
                fun settle() = repeat(5) { time += 250_000_000L; surface.render(time).close() }
                fun arrow(label: String) = surface.nodes().single {
                    label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
                fun step(label: String) {
                    assertTrue(arrow(label).config[SemanticsActions.OnClick].action!!.invoke())
                    settle()
                }
                settle()
                assertTrue(SemanticsProperties.Disabled in arrow("下一周").config)
                step("上一周")
                assertTrue(surface.hasText("5 分钟"))
                val day = surface.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "stats-day-0" }
                assertTrue(day.config[SemanticsActions.OnClick].action!!.invoke())
                settle()
                assertTrue(surface.hasText("当周合计"))
                step("上一周")
                assertTrue(surface.hasText("3 分钟"))
                assertFalse(surface.hasText("当周合计"))
                assertTrue(SemanticsProperties.Disabled in arrow("上一周").config)
                step("下一周")
                step("下一周")
                assertTrue(surface.hasText("本周　本机播放时长"))
            }
        } finally {
            preferences.removeNode()
        }
    }

    @Test
    fun officialChartLoadsIndependentlyAndHoverOpensThePointedChart() {
        val catalog = CompletableDeferred<List<PlaylistSummary>>()
        val firstTracks = CompletableDeferred<List<TrackSummary>>()
        val charts = runBlocking { LocalIeyRepository.chartCatalog() }
        val (first, second, third) = charts
        val requests = mutableListOf<ULong>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun chartCatalog() = catalog.await()
            override suspend fun chartTracks(id: ULong): List<TrackSummary> {
                requests += id
                return if (id == first.id) firstTracks.await() else LocalIeyRepository.chartTracks(id)
            }
        }
        val player = PlayerState(root = Tab.Discover, repository = repo)
        val view = scene(1440, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun draw(frames: Int = 6) = repeat(frames) { time += 16_666_667; view.render(time).close() }
        fun tag(id: String) = view.nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun tab(id: ULong) = assertNotNull(tag("chart-tab-$id"))
        fun select(id: ULong) {
            check(tab(id).config[SemanticsActions.OnClick].action!!.invoke())
            draw(25)
        }
        fun capture(name: String) {
            view.render(time).use { image ->
                image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        }
        try {
            draw()
            assertNotNull(tag("chart-loading"))
            capture("discover-chart-loading")
            catalog.complete(charts)
            draw()
            tab(second.id)
            assertEquals(listOf(first.id), requests)
            assertNotNull(tag("chart-loading"))
            select(second.id)
            val song = runBlocking { LocalIeyRepository.chartTracks(second.id) }.first()
            assertNotNull(tag("chart-song-${second.id}-${song.id}"))
            firstTracks.complete(listOf(song))
            select(first.id)
            select(second.id)
            assertEquals(1, requests.count { it == second.id })

            val before = tab(charts.last().id).boundsInRoot.left
            view.sendPointerEvent(PointerEventType.Move, tab(third.id).boundsInRoot.center, type = PointerType.Mouse)
            draw(35)
            val arrow = assertNotNull(tag("chart-open-${third.id}")).boundsInRoot.center
            assertTrue(tab(charts.last().id).boundsInRoot.left > before + 30f)
            assertTrue(tab(second.id).config[SemanticsProperties.Selected])
            assertFalse(third.id in requests)
            view.sendPointerEvent(PointerEventType.Move, arrow, type = PointerType.Mouse)
            draw(12)
            capture("discover-chart-hover")
            view.sendPointerEvent(PointerEventType.Press, arrow, type = PointerType.Mouse)
            view.sendPointerEvent(PointerEventType.Release, arrow, type = PointerType.Mouse)
            draw()
            assertEquals("list/${third.id}", player.stack.last())
        } finally { view.close() }
    }

    @Test
    fun chartTabsProvideAnOpenActionOnTouchAndKeyboardFocus() {
        for (width in listOf(390, 1440)) {
            val player = PlayerState(root = Tab.Discover)
            val view = scene(width, 900, Gesture()) { IeyApp(player, runClock = false) }
            var time = 0L
            fun draw() = repeat(30) { time += 16_666_667; view.render(time).close() }
            fun node(tag: String) = view.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            try {
                draw()
                val target = player.charts.last().playlist
                val tab = assertNotNull(node("chart-tab-${target.id}"))
                if (width == 390) {
                    view.sendPointerEvent(PointerEventType.Press, tab.boundsInRoot.center, type = PointerType.Touch)
                    view.sendPointerEvent(PointerEventType.Release, tab.boundsInRoot.center, type = PointerType.Touch)
                } else {
                    check(tab.config[SemanticsActions.RequestFocus].action!!.invoke())
                }
                draw()
                val open = assertNotNull(node("chart-open-${target.id}"))
                assertTrue(open.boundsInRoot.width >= 36f, "width=$width, arrow=${open.boundsInRoot}")
                check(open.config[SemanticsActions.OnClick].action!!.invoke())
                draw()
                assertEquals("list/${target.id}", player.stack.last())
            } finally { view.close() }
        }
    }

    @Test
    fun browseChartsLibraryAndSearchFacetsThroughTheShell() {
        val state = PlayerState()
        val gesture = Gesture()
        val scene = scene(1440, 900, gesture) { IeyApp(state, runClock = false) }
        var time = 0L
        fun settle() {
            repeat(3) {
                time += 500_000_000
                scene.render(time).close()
            }
        }
        fun press(label: String, within: String? = null) {
            val text =
                scene.nodes().firstOrNull { node ->
                    (within == null || generateSequence(node) { it.parent }.any {
                        it.config.getOrNull(SemanticsProperties.TestTag) == within
                    }) && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                        it.text == label
                    }
                } ?: error("在 ${state.stack.last()} 找不到 $label")
            val control =
                generateSequence(text) { it.parent }
                    .firstOrNull { SemanticsActions.OnClick in it.config } ?: error("$label 缺少点击操作")
            assertTrue(control.config[SemanticsActions.OnClick].action!!.invoke())
            settle()
        }
        fun waitForText(label: String) {
            val until = System.nanoTime() + 3_000_000_000L
            while (!scene.hasText(label) && System.nanoTime() < until) {
                Thread.sleep(20)
                settle()
            }
            assertTrue(scene.hasText(label), "在 ${state.stack.last()} 等待 $label")
        }
        fun openRelease(id: Int) {
            fun art() = scene.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "release-art-$id" }
            val until = System.nanoTime() + 3_000_000_000L
            while (art() == null && System.nanoTime() < until) {
                Thread.sleep(20)
                settle()
            }
            val point = assertNotNull(art(), "等待专辑封面 $id").boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, point)
            scene.sendPointerEvent(PointerEventType.Release, point)
            settle()
        }
        try {
            settle()
            press("发现")
            assertTrue(scene.hasText("原创榜"))
            press("新歌榜")
            assertEquals(Tab.Discover.name, state.stack.last())
            fun tagged(id: String) = scene.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == id }
            scene.sendPointerEvent(PointerEventType.Move, tagged("chart-tab-3779629").boundsInRoot.center, type = PointerType.Mouse)
            settle()
            check(tagged("chart-open-3779629").config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertEquals("list/3779629", state.stack.last())
            press("音乐库")
            assertTrue(scene.hasText("自建与收藏歌单"))
            press("自建与收藏歌单")
            assertEquals("userplaylists", state.stack.last())
            assertTrue(scene.hasText(state.userLists.first().name))
            state.pop()
            settle()
            press("听歌统计")
            assertEquals("stats", state.stack.last())
            waitForText("歌曲播放排行")
            press("首页")
            for ((title, route) in
                listOf("今日推荐" to "daily", "最近听过" to "recent", "推荐歌单" to "playlists")) {
                // The rail can also contain the same heading. Exercise the canvas title itself.
                val canvasTitle =
                    scene.nodes().last { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                            it.text == title
                        }
                    }
                val link =
                    generateSequence(canvasTitle) { it.parent }
                        .first { SemanticsActions.OnClick in it.config }
                assertTrue(link.config[SemanticsActions.OnClick].action!!.invoke())
                settle()
                assertEquals(route, state.stack.last())
                state.pop()
                settle()
            }
            press("搜索音乐")
            assertEquals(Tab.Search.name, state.stack.last())
            fun enterSearch(value: String) {
                val input = scene.nodes().single { SemanticsActions.SetText in it.config }
                assertTrue(input.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
                settle()
                assertEquals(value, state.query)
            }
            press("歌手")
            assertTrue(scene.hasText("最近听过的歌手"))
            enterSearch("青苔")
            waitForText("青苔与石")
            press("青苔与石")
            assertEquals(listOf("青苔"), state.searchHistory.terms)
            assertTrue(state.stack.last().startsWith("artist/"))
            waitForText("热门歌曲")
            val releases = scene.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "artist-releases-tab" }
            assertTrue(releases.config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            openRelease(6003)
            assertEquals("album/6003", state.stack.last())
            waitForText("林雾")
            state.pop()
            settle()
            waitForText("山野手记")
            state.pop()
            settle()
            press("专辑", within = "route-Search")
            assertEquals(3, state.facet, "返回搜索后应该可以直接切换专辑筛选")
            enterSearch("春日")
            waitForText("春日通信")
            openRelease(6002)
            assertEquals("album/6002", state.stack.last())
            waitForText("花房来信")
            gesture.start()
            gesture.progress(.6f)
            settle()
            gesture.cancel()
            settle()
            assertEquals("album/6002", state.stack.last())
            gesture.finish()
            settle()
            press("歌单")
            enterSearch("")
            assertTrue(scene.hasText("午夜放映室"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun homeCardsPlayAndPlaylistSelectionOwnsItsPreview() {
        val releaseSecond = CompletableDeferred<Unit>()
        val repo =
            object : IeyRepository by LocalIeyRepository {
                override suspend fun playlistDetail(
                    id: ULong,
                    offset: Int,
                    limit: Int,
                ): PlaylistDetail {
                    if (id == 9001uL) releaseSecond.await()
                    return LocalIeyRepository.playlistDetail(id, offset, limit)
                }
            }
        val player = PlayerState(repository = repo)
        val scene = scene(1440, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun settle() {
            repeat(5) {
                scene.render(time).close()
                time += 180_000_000L
            }
        }
        fun tag(value: String) =
            scene.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == value }
        fun press(at: Offset) {
            scene.sendPointerEvent(PointerEventType.Press, at)
            scene.sendPointerEvent(PointerEventType.Release, at)
            settle()
        }
        try {
            settle()
            val cards = (0..3).map { tag("daily-card-$it").boundsInRoot }
            assertTrue(
                cards.zipWithNext().all { (left, right) ->
                    left.width >= right.width - 1f && left.right <= right.left + 1f
                }
            )
            press(cards.last().center)
            assertEquals(player.daily[3].id, player.track?.id)
            assertEquals("daily", player.queueSource)
            assertEquals(216f, cards.first().height)
            val dragStart = cards[1].center
            scene.sendPointerEvent(PointerEventType.Press, dragStart, type = PointerType.Touch)
            for (step in 1..10) {
                val pointer = dragStart - Offset(step * 28f, 0f)
                scene.sendPointerEvent(PointerEventType.Move, pointer, type = PointerType.Touch)
                scene.render(time).close()
                time += 24_000_000L
                val visible = scene.nodes().filter {
                    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("daily-card-") == true
                }.map { it.boundsInRoot }.filter { it.width > 2f }.sortedBy { it.left }
                assertTrue(visible.size >= 2 && visible.zipWithNext().all { (l, r) -> l.right <= r.left + 1f })
            }
            scene.sendPointerEvent(PointerEventType.Release, dragStart - Offset(280f, 0f), type = PointerType.Touch)
            settle()
            val fm = tag("fm-panel").boundsInRoot
            val recent = tag("recent-panel").boundsInRoot
            assertEquals(tag("track-row-${player.recent.first().id}").boundsInRoot.top, fm.top)
            assertTrue(tag("fm-heading").boundsInRoot.bottom < fm.top)
            val fmCover = tag("fm-cover").boundsInRoot
            val fmPlay = scene.nodes().first { "播放私人 FM" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.boundsInRoot
            assertEquals(90f, fmCover.width)
            assertTrue(fmCover.center.y > fmPlay.center.y + 32f && fmCover.right < fmPlay.left)
            assertTrue(fmCover.top > fm.top + 30f && fmCover.bottom < tag("fm-waveform").boundsInRoot.center.y)
            assertEquals(fm.bottom, recent.bottom)
            assertEquals(20f, recent.top - cards.first().bottom)
            val homeScroll = tag("home-scroll").config[SemanticsActions.ScrollBy].action!!
            assertTrue(homeScroll.invoke(0f, 1600f))
            settle()
            fun cover(page: Int) = tag("deck-cover-${player.playlists[page].id}").boundsInRoot
            val first = cover(0)
            assertEquals(248f, first.height)
            assertEquals(first.height, first.width)
            press(Offset(first.center.x, first.bottom + 6f))
            assertTrue(tag("playlist-loading").boundsInRoot.width > 0)
            scene.sendPointerEvent(
                PointerEventType.Scroll,
                first.center,
                scrollDelta = Offset(0f, 1f),
                type = PointerType.Mouse,
            )
            assertEquals(first, cover(1), "轻触触控板不能换卡")
            scene.sendPointerEvent(PointerEventType.Scroll, first.center,
                scrollDelta = Offset(0f, 3f), type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Scroll, first.center,
                scrollDelta = Offset(0f, 4f), type = PointerType.Mouse)
            releaseSecond.complete(Unit)
            settle()
            val selected = player.playlists[2]
            val page = runBlocking { LocalIeyRepository.playlistDetail(selected.id) }
            val preview = tag("playlist-preview").boundsInRoot
            val rows =
                scene.nodes().filter {
                    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("track-row-") ==
                        true && preview.contains(it.boundsInRoot.center)
                }
            assertEquals(
                page.tracks.take(5).map { "track-row-${it.id}" },
                rows.map { it.config[SemanticsProperties.TestTag] },
            )
            press(rows.last().boundsInRoot.center)
            assertEquals(page.tracks[4].id, player.track?.id)
            assertEquals(page.tracks, player.upcoming)
            scene.tap("暂停推荐歌单")
            settle()
            assertFalse(player.playing)
            val deck = tag("deck-cover-${selected.id}").boundsInRoot
            press(Offset(deck.center.x, deck.bottom + 5f))
            val third = cover(3)
            assertEquals(first, third, "切换牌堆时首页应保持滚动位置")
            scene.sendPointerEvent(PointerEventType.Press, third.center)
            scene.sendPointerEvent(PointerEventType.Move, third.center + Offset(0f, 24f))
            scene.sendPointerEvent(PointerEventType.Move, third.center + Offset(0f, 90f))
            scene.sendPointerEvent(PointerEventType.Release, third.center + Offset(0f, 90f))
            settle()
            assertEquals(first, cover(2), "下拖应返回上一张")
            // Each continuous gesture advances at most one sleeve.
            val start = first.center - Offset(0f, 60f)
            val end = start + Offset(0f, 120f)
            fun mouse(type: PointerEventType, point: Offset, down: Boolean) {
                scene.sendPointerEvent(type, point, type = PointerType.Mouse,
                    buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = down))
                settle()
            }
            mouse(PointerEventType.Move, start, false)
            mouse(PointerEventType.Press, start, true)
            mouse(PointerEventType.Move, end, true)
            mouse(PointerEventType.Release, end, false)
            assertEquals(first, cover(1))
            mouse(PointerEventType.Press, end, true)
            mouse(PointerEventType.Move, start, true)
            mouse(PointerEventType.Release, start, false)
            assertEquals(first, cover(2))

            press(Offset(first.center.x, first.bottom + 18f))
            assertEquals(first, cover(4), "第二层露边应切至对应歌单")
            press(cover(4).center)
            assertEquals("list/${player.playlists[4].id}", player.stack.last())
        } finally {
            scene.close()
        }
    }

    @Test
    fun queueEditingSupportsBothTrackpadDirectionsWithoutChangingThePlayingSong() {
        val player = PlayerState().apply { reduced = true }
        runBlocking { player.loadDaily() }
        player.play(player.daily.first(), player.daily)
        player.queue = true
        val surface = scene(420, 800, Gesture()) { MaterialTheme { QueuePanel(player, false, Modifier.fillMaxSize()) } }
        try {
            fun settle() = repeat(14) { surface.render(System.nanoTime()).close(); Thread.sleep(18) }
            settle()
            val edit = assertNotNull(surface.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == "编辑" } == true }, "待播队列未显示编辑入口")
            val at = edit.boundsInRoot.center
            surface.sendPointerEvent(PointerEventType.Press, at)
            surface.sendPointerEvent(PointerEventType.Release, at)
            settle()
            assertTrue(surface.hasText("完成"))
            val next = player.nextInQueue[2]
            fun swipe(units: Float) {
                val row = assertNotNull(surface.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "queued-${next.id}" }, "待播歌曲未显示")
                surface.sendPointerEvent(PointerEventType.Scroll, row.boundsInRoot.center,
                    scrollDelta = Offset(units, 0f), type = PointerType.Mouse)
                settle()
            }
            swipe(-1f)
            assertEquals(next, player.nextInQueue[2])
            swipe(-14f)
            assertEquals(next, player.nextInQueue.first())
            swipe(14f)
            assertFalse(next in player.nextInQueue)
            assertEquals(player.daily.first(), player.track)
        } finally {
            surface.close()
        }
    }

    @Test
    fun fmLikesAndDiscardApplyToItsOwnSong() = runBlocking {
        val player = PlayerState()
        player.loadDaily()
        player.prepareFm()
        val fm = checkNotNull(player.fmTrack)
        assertNotEquals(fm.id, player.track?.id)
        player.favorite(fm)
        assertTrue(player.isLiked(fm.id))
        player.advanceFm(discard = true)
        assertTrue(player.fmActive)
        assertTrue(player.upcoming.none { it.id == fm.id })
        val next = player.fmTrack
        player.advanceFm(discard = false)
        assertNotEquals(next, player.fmTrack)
        assertTrue(next in player.upcoming)
    }

    @Test
    fun directionalArtworkBlurGraduallyRemovesDetailWithoutATint() {
        for (fade in ArtworkFade.entries) {
            val image = frame(200, 200) {
                Canvas(Modifier.fillMaxSize().artworkFade(fade, Color.Transparent)) {
                    drawRect(Color.White)
                    for (n in 0 until 200 step 8) {
                        if (fade.horizontal) {
                            drawRect(Color.Black, Offset(0f, n.toFloat()), androidx.compose.ui.geometry.Size(size.width, 4f))
                        } else {
                            drawRect(Color.Black, Offset(n.toFloat(), 0f), androidx.compose.ui.geometry.Size(4f, size.height))
                        }
                    }
                }
            }
            fun contrastAt(t: Float): Int {
                val band = (200 * (fade.clearAt + (fade.softAt - fade.clearAt) * t)).toInt().coerceIn(0, 199)
                fun sample(n: Int) = (if (fade.horizontal) image.getRGB(band, n) else image.getRGB(n, band)) and 255
                return abs(sample(49) - sample(53))
            }
            assertEquals(255, contrastAt(0f), fade.name)
            assertTrue(contrastAt(.36f) in 1..254, fade.name)
            val residual = contrastAt(1f)
            assertTrue(residual <= 13, "${fade.name} retained $residual of 255 contrast levels")
        }
    }

    @Test
    fun bannerShadeHasNoAbruptBandOnLightArtwork() {
        val palette = AmbientPalette(Color.White, Color.Black, Color.White, Color.Black)
        val image = frame(120, 200) {
            Canvas(Modifier.fillMaxSize().progressiveBottomBlur(palette)) { drawRect(Color.White) }
        }
        val samples = (0 until 200).map { image.getRGB(60, it) and 255 }
        assertEquals(255, samples.first())
        assertTrue(samples.last() < 90)
        assertTrue(samples.zipWithNext().all { (a, b) -> a - b in -1..4 })
    }

    @Test
    fun artistFadeSamplesTheCoverOutsideItsBounds() {
        val color = Color(0xff44a08f)
        val frame = frame(140, 100) {
            Box(Modifier.fillMaxSize().artworkFade(ArtworkFade.PortraitLeft, Color.Transparent, sourceLeft = 39.4.dp)) {
                Canvas(Modifier.align(Alignment.CenterEnd).size(100.dp)) { drawRect(color) }
            }
        }
        for (x in listOf(2, 22, 39, 40, 90)) assertEquals(color.toArgb(), frame.getRGB(x, 50))
    }

    @Test
    fun filteredPhotoStopsAtTheBiographyBackground() {
        val panel = Color(0xff243238)
        for (fade in listOf(ArtworkFade.PortraitLeft, ArtworkFade.PortraitBottom)) {
            val image = frame(180, 160) {
                Box(Modifier.fillMaxSize().background(panel)) {
                    Canvas(Modifier.offset(50.dp, 20.dp).size(100.dp).artworkFade(fade, panel)) {
                        drawRect(Color.White)
                    }
                }
            }
            assertEquals(panel.toArgb(), image.getRGB(45, 55))
            assertEquals(panel.toArgb(), image.getRGB(100, 125))
            if (fade.horizontal) assertEquals(panel.toArgb(), image.getRGB(50, 55))
            else assertEquals(panel.toArgb(), image.getRGB(100, 119))
        }
    }

    @Test
    fun tappingACoverResumesTheSameSelectionAcrossSongPages() {
        val (album, artist) = runBlocking {
            LocalIeyRepository.searchAlbums("", 0, 1).first() to LocalIeyRepository.searchArtists("", 0, 1).first()
        }
        for ((route, source) in listOf("album/${album.id}" to "album/${album.id}",
            "artist/${artist.id}" to "artist/${artist.id}", Tab.Profile.name to "recent")) {
            val player = PlayerState().apply {
                reduced = true
                if (route == Tab.Profile.name) selectTab(Tab.Profile) else open(route)
            }
            val view = scene(1280, if (route == Tab.Profile.name) 2100 else 1100, Gesture()) { IeyApp(player, runClock = false) }
            try {
                fun settle() = repeat(6) { view.render(System.nanoTime()).close() }
                settle()
                val cover = checkNotNull(view.nodes().firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("song-cover-") == true &&
                        !node.boundsInRoot.isEmpty
                }) { "$route 缺少可见的歌曲封面" }
                val id = cover.config[SemanticsProperties.TestTag].substringAfterLast('-').toULong()
                fun click() {
                    view.sendPointerEvent(PointerEventType.Press, cover.boundsInRoot.center)
                    view.sendPointerEvent(PointerEventType.Release, cover.boundsInRoot.center)
                    settle()
                }
                click()
                assertEquals(id, player.track?.id, route)
                assertEquals(source, player.queueSource, route)
                assertTrue(player.playing, route)
                player.seekMs(8_000)
                click()
                assertFalse(player.playing, route)
                click()
                assertTrue(player.playing, route)
                assertEquals(8_000L, player.positionMs, route)
            } finally { view.close() }
        }
    }

    @Test
    fun trackHoverColorsOnlyThatItemAndNeverRetintsTheShell() {
        val player = PlayerState().apply { reduced = true }
        val scene = scene(1440, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun capture(): BufferedImage {
            repeat(6) {
                scene.render(time).close()
                time += 200_000_000L
            }
            return scene.render(time).use { image ->
                image.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
            }
        }
        try {
            val original = capture()
            val track = player.recent[1]
            val accent = checkNotNull(player.trackPalette(track.sleeve)).c0
            val row =
                scene
                    .nodes()
                    .first {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "track-row-${track.id}"
                    }
                    .boundsInRoot
            val left = Offset(row.left + row.width * .57f, row.top + 9f)
            val right = Offset(row.left + row.width * .77f, left.y)
            fun move(to: Offset) =
                scene.sendPointerEvent(PointerEventType.Move, to, type = PointerType.Mouse)
            fun color(image: BufferedImage, at: Offset) =
                Color(image.getRGB(at.x.toInt(), at.y.toInt()))
            fun distance(a: Color, b: Color) =
                abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
            move(left)
            val hovered = capture()
            save("expanded_dark_home_hover", hovered)
            assertTrue(
                distance(color(hovered, left), accent) < distance(color(original, left), accent)
            )
            for (point in listOf(Offset(9f, 72f), Offset(880f, 29f), Offset(1410f, 790f), row.center.copy(y = row.top - 5f))) {
                assertEquals(color(original, point), color(hovered, point), "悬停改变了行外的像素 $point")
            }
            move(right)
            assertEquals(color(hovered, left), color(capture(), left))
            move(Offset(3f, 3f))
            assertEquals(color(original, left), color(capture(), left))
        } finally {
            scene.close()
        }
    }

    @Test
    fun backgroundModesUseCoverTonesOnTheirSelectedSurfaces() {
        assertEquals(BackgroundStyle.PlayerStageOnly, PlayerState().style)
        val palette = Sleeve(6000uL, null).palette
        for (dark in listOf(true, false)) {
            val image =
                frame(480, 80) {
                    IeyTheme(palette, dark) {
                        Row {
                            for (style in BackgroundStyle.entries) {
                                for (stage in listOf(false, true)) {
                                    AmbientFlowBackground(
                                        palette,
                                        dark,
                                        style,
                                        true,
                                        stage,
                                        false,
                                        Modifier.size(80.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            val scheme = ambientScheme(palette, dark)
            for ((i, style) in BackgroundStyle.entries.withIndex()) {
                for ((j, stage) in listOf(false, true).withIndex()) {
                    val x = 80 * (2 * i + j)
                    val samples =
                        listOf(8 to 8, 70 to 12, 16 to 64, 64 to 62).map { (dx, y) ->
                            Color(image.getRGB(x + dx, y)).hex()
                        }
                    if (
                        style == BackgroundStyle.FullAmbientFlow ||
                            style == BackgroundStyle.PlayerStageOnly && stage
                    )
                        assertTrue(samples.distinct().size >= 3, "流光取样 $samples")
                    else
                        assertEquals(
                            listOf(
                                (if (stage) scheme.surface else scheme.surfaceContainerLow).hex()
                            ),
                            samples.distinct(),
                        )
                }
            }
        }
    }

    @Test
    fun ambientContrastForEverySleeve() {
        for (song in runBlocking { LocalIeyRepository.dailySongs() }) {
            var sampled: AmbientPalette? = null
            frame(32, 32) {
                Artwork(song.sleeve, Modifier.fillMaxSize(), onPalette = { sampled = it })
            }
            verifyAmbientContrast(song.name, checkNotNull(sampled))
            verifyAmbientContrast(song.name + "加载中", song.sleeve.palette)
            val night = tones(song.sleeve.palette, true)
            val day = tones(song.sleeve.palette, false)
            night.forEach { assertTrue(1.05f / (it.luminance() + .05f) >= 7f) }
            day.forEach { assertTrue((it.luminance() + .05f) / .07f >= 7f) }
        }
    }

    @Test
    fun dailyAndDockResumeWhileFmUsesItsOwnQueue() {
        val state = PlayerState(initialPositionSeconds = 94)
        val scene = scene(1440, 900, Gesture()) { IeyApp(state, runClock = false) }
        var time = 0L
        fun advance() {
            repeat(4) {
                scene.render(time).close()
                time += 16_666_667L
            }
        }
        fun description(label: String) =
            scene
                .nodes()
                .single {
                    label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
                .boundsInRoot
        try {
            advance()
            val warm = checkNotNull(state.sampledPalette)
            println(
                "落日航线 sampled=${warm.colors.map { it.hex() }} primary=${ambientScheme(warm, true).primary.hex()}"
            )
            assertTrue(warm.c0.red > warm.c0.blue)
            verifyAmbientContrast("落日航线实采", warm)
            fun hero() =
                scene.nodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "daily-play"
                }
            assertEquals(48f, hero().boundsInRoot.height)
            assertTrue(hero().config[SemanticsActions.OnClick].action!!.invoke())
            advance()
            assertFalse(state.playing)
            scene.tap("播放")
            advance()
            assertTrue(state.playing)
            assertEquals(94, state.seconds)
            assertEquals(0f, state.expansionTarget)
            state.skip(1)
            advance()
            val cool = checkNotNull(state.sampledPalette)
            assertTrue(cool.c0.blue > cool.c0.red)
            state.skip(-1)
            advance()
            assertEquals(warm, state.sampledPalette)
            val rail =
                scene.nodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "navigation-rail"
                }
            val title =
                rail.subtree().single { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                        it.text == state.playlists.first().name
                    }
                }
            assertEquals(20f, rail.boundsInRoot.right - title.boundsInRoot.right)
            scene.tap("播放私人 FM")
            advance()
            assertEquals(runBlocking { LocalIeyRepository.personalFm() }, state.upcoming)
            assertTrue(state.fmActive && state.playing)
            assertEquals(72f, description("暂停私人 FM").width)
            val dislike = description("丢弃 FM 曲目")
            val next = description("下一首 FM")
            assertEquals(48f, next.width)
            assertEquals(48f, next.height)
            assertTrue(dislike.right < next.left)
            val before = state.fmTrack?.id
            val edge = Offset(next.right - 5f, next.center.y)
            scene.sendPointerEvent(PointerEventType.Press, edge)
            scene.sendPointerEvent(PointerEventType.Release, edge)
            advance()
            assertNotEquals(before, state.fmTrack?.id)
            scene.tap("暂停私人 FM")
            advance()
            assertFalse(state.playing)
            state.open("daily")
            repeat(20) { advance() }
            val scroll =
                scene.nodes().single {
                    it.config
                        .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                        ?.maxValue
                        ?.invoke()
                        ?.let { max -> max > 0f } == true
                }
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 1200f))
            repeat(20) { advance() }
            val lastTitle =
                scene
                    .nodes()
                    .single { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                            it.text == state.daily.last().name
                        }
                    }
                    .boundsInRoot
            val dock =
                scene
                    .nodes()
                    .single { it.config.getOrNull(SemanticsProperties.TestTag) == "player-surface" }
                    .boundsInRoot
            assertTrue(lastTitle.height > 0f && lastTitle.bottom <= dock.top - 12f)
        } finally {
            scene.close()
        }
    }

    @Test
    fun draggingFlattensTheWaveAndReleaseRestoresIt() {
        var fraction by mutableFloatStateOf(.6f)
        val scene =
            scene(300, 48, Gesture()) {
                IeyTheme(Sleeve(6000u, null).palette, true) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        Wave({ fraction }, 1f, { 0f }, Modifier.fillMaxWidth(), accent = Color.White) {
                            fraction = it
                        }
                    }
                }
            }
        var time = 0L
        fun advance(count: Int) {
            repeat(count) {
                scene.render(time).close()
                time += 16_666_667L
            }
        }
        fun strokeHeight(): Int {
            val image =
                scene.render(time).use { frame ->
                    frame.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
                }
            return (0 until 48).count { y ->
                (12..80).any { x -> (image.getRGB(x, y) and 255) > 180 }
            }
        }
        try {
            advance(4)
            val moving = strokeHeight()
            assertTrue(moving > 8)
            scene.sendPointerEvent(PointerEventType.Press, Offset(120f, 24f))
            scene.sendPointerEvent(PointerEventType.Move, Offset(180f, 24f))
            advance(1)
            scene.sendPointerEvent(PointerEventType.Move, Offset(220f, 24f))
            advance(40)
            assertEquals(4, strokeHeight())
            assertEquals((220f - 7f) / 286f, fraction, .01f)
            scene.sendPointerEvent(PointerEventType.Release, Offset(220f, 24f))
            advance(40)
            assertEquals(moving, strokeHeight())
            scene.sendPointerEvent(PointerEventType.Press, Offset(80f, 24f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(80f, 24f))
            advance(2)
            assertEquals((80f - 7f) / 286f, fraction, .01f)
        } finally {
            scene.close()
        }
    }

    @Test
    fun densityAndPlayback() = runBlocking {
        assertEquals(SizeClass.Medium, IeyDensityTokens.at(839.dp).size)
        assertEquals(SizeClass.Expanded, IeyDensityTokens.at(840.dp).size)
        val s = PlayerState()
        s.loadDaily()
        s.skip(-1)
        assertEquals(s.daily.last(), s.track)
        s.play(s.daily[5], s.daily)
        s.loadStream(s.track!!.id)
        assertEquals(30, s.seconds)
        s.seek(999)
        assertEquals(60, s.seconds)
        s.tick()
        assertEquals(s.daily[6], s.track)
        s.open("list/9000")
        s.open("list/9000")
        assertEquals(2, s.stack.size)
        s.selectTab(Tab.Library)
        s.pop()
        assertEquals(listOf("Library"), s.stack)
    }
}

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
import androidx.compose.ui.platform.testTag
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
import kotlinx.coroutines.launch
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

    private fun ImageComposeScene.chooseItem(label: String) {
        val text = nodes().first { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } }
        val item = generateSequence(text) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(item.config[SemanticsActions.OnClick].action!!.invoke())
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
    @Test
    fun materialSegmentedListSample() {
        val labels = listOf("歌词对齐", "柔化远处歌词", "歌词字号", "显示译文", "显示音译", "逐字高亮")
        for (dark in listOf(true, false)) {
            save("material_segments_$dark", frame(390, 428) {
                IeyTheme(remember { PlayerState(dark).appPalette.palette }, dark) {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(androidx.compose.material3.ListItemDefaults.SegmentedGap)) {
                        androidx.compose.material3.Text("歌词", Modifier.padding(start = 16.dp, bottom = 8.dp),
                            style = MaterialTheme.typography.titleMedium)
                        labels.forEachIndexed { index, label ->
                            val value = when (index) { 0 -> "左对齐"; 2 -> "标准"; else -> null }
                            androidx.compose.material3.SegmentedListItem(onClick = {},
                                shapes = androidx.compose.material3.ListItemDefaults.segmentedShapes(index, labels.size),
                                supportingContent = if (index == 4) ({ androidx.compose.material3.Text("有音译时，在原词下方显示读音") }) else null,
                                trailingContent = {
                                    if (value == null) androidx.compose.material3.Switch(index != 4, null)
                                    else Row(verticalAlignment = Alignment.CenterVertically) {
                                        androidx.compose.material3.Text(value)
                                        Symbol(Glyph.Down)
                                    }
                                }) { androidx.compose.material3.Text(label) }
                        }
                    }
                }
            })
        }
    }

    @Test
    fun narrowLargeTypeKeepsNavigationAndPlaybackReachable() {
        for (name in listOf("Home", "Discover", "Library", "Search", "Playlist", "Player")) {
            val state = PlayerState(expanded = if (name == "Player") 1f else 0f,
                root = Tab.entries.find { it.name == name && it != Tab.Search } ?: Tab.Home)
            if (name == "Search") state.openSearch()
            if (name == "Playlist") state.open("list/9000")
            save("large_type_$name", frame(320, 740, settleFrames = 20, verify = {
                if (name == "Player") {
                    assertTrue(nodes().any { SemanticsActions.SetProgress in it.config && it.boundsInRoot.height >= 48f })
                } else {
                    val bar = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "bottom-tabs" }
                    assertEquals(4, bar.subtree().count { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab })
                    assertEquals(1, bar.subtree().count { it.config.getOrNull(SemanticsProperties.Selected) == true })
                    val dock = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "player-surface" }
                    assertTrue(dock.boundsInRoot.bottom <= bar.boundsInRoot.top)
                    if (name == "Library") {
                        val play = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "library-favorite-play" }
                        val layouts = mutableListOf<TextLayoutResult>()
                        play.subtree().forEach { it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) }
                        val label = layouts.single()
                        assertEquals(1, label.lineCount, label.layoutInput.text.text)
                        assertFalse(label.isLineEllipsized(0))
                    }
                }
            }) {
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(1f, 1.6f), LocalMobileUi provides true) {
                    IeyApp(state, runClock = false)
                }
            })
        }
    }

    @Test
    fun segmentedSettingsAndResponsiveLayouts() {
        for ((width, scale) in listOf(390 to 1f, 320 to 1.6f, 840 to 1.5f)) {
            for (dark in listOf(true, false)) {
                val state = PlayerState(dark)
                val image = frame(width, if (scale > 1f) 960 else 480, verify = {
                    assertTrue(hasText("歌词对齐"))
                    assertTrue(hasText("逐字高亮"))
                    for (node in nodes()) {
                        val getLayout = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: continue
                        val text = mutableListOf<TextLayoutResult>()
                        if (getLayout(text)) for (layout in text) {
                            val last = layout.lineCount - 1
                            val fits = layout.getLineEnd(last) == layout.layoutInput.text.length &&
                                layout.getLineBottom(last) <= layout.size.height + 1f &&
                                (0..last).all { !layout.isLineEllipsized(it) && layout.getLineRight(it) <= layout.size.width + 1f }
                            assertTrue(fits, "设置文字溢出 $width / $scale: ${layout.layoutInput.text} ${layout.size} ${layout.getLineRight(last)} x ${layout.getLineBottom(last)}")
                        }
                    }
                }) {
                    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                        androidx.compose.ui.unit.Density(1f, scale)) {
                        IeyTheme(state.appPalette.palette, dark) {
                            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(18.dp)) {
                                androidx.compose.material3.Text("播放器显示", style = MaterialTheme.typography.headlineSmall)
                                SegmentedSettings("歌词") { lyricChoices(state) }
                            }
                        }
                    }
                }
                save("segmented_settings_${width}_$dark", image)
            }
            val state = PlayerState(true, 0f, Tab.Profile)
            save("responsive_profile_$width", frame(width, 900, settleFrames = 15, verify = {
                fun card(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
                val likes = card("listener-likes")
                val stats = card("listener-stats")
                if (likes.top == stats.top) assertEquals(likes.height, stats.height, 1f)
                assertFalse(likes.overlaps(stats))
            }) {
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(1f, scale), LocalMobileUi provides (width < 600)) {
                    IeyApp(state, runClock = false)
                }
            })
        }
    }

    @Test
    fun playerOverflowInBothThemes() {
        for (dark in listOf(true, false)) {
            val state = PlayerState(dark, 1f, initialPositionSeconds = 94)
            save("player_menu_$dark", frame(390, 844, afterLayout = { tap("更多播放操作") },
                settleFrames = 40, verify = { assertTrue(hasText("编辑快捷按钮")) }) {
                IeyApp(state, runClock = false)
            })
        }
    }

    @Test
    fun coverFollowsTouchImmediatelyAndSettlesAfterRelease() {
        val state = PlayerState(expanded = 1f)
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun frame() { time += 16_666_667L; view.render(time).close() }
        fun cover() = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "travel-sleeve"
        }.boundsInRoot
        fun touch(type: PointerEventType, point: Offset) {
            view.sendPointerEvent(type, point, timeMillis = time / 1_000_000L, type = PointerType.Touch)
            frame()
        }
        try {
            repeat(30) { frame() }
            val origin = cover()
            for (reduced in listOf(false, true)) {
                state.reduced = reduced
                repeat(4) { frame() }
                val before = state.track?.id
                touch(PointerEventType.Press, origin.center)
                touch(PointerEventType.Move, origin.center - Offset(32f, 0f))
                val right = cover().right
                touch(PointerEventType.Move, origin.center - Offset(96f, 0f))
                assertEquals(64f, right - cover().right, 1f, "Cover should follow the finger within one frame")
                touch(PointerEventType.Release, origin.center - Offset(96f, 0f))
                assertTrue(state.track?.id != before)
                if (reduced) assertEquals(origin.right, cover().right, 1f)
                else {
                    assertTrue(cover().right < origin.right)
                    // Catch the returning cover. A short second gesture must not count the residual offset.
                    val selected = state.track?.id
                    val point = cover().center
                    touch(PointerEventType.Press, point)
                    touch(PointerEventType.Move, point - Offset(26f, 0f))
                    touch(PointerEventType.Release, point - Offset(26f, 0f))
                    assertEquals(selected, state.track?.id)
                }
                repeat(45) { frame() }
                assertEquals(origin.right, cover().right, 1f)
            }
        } finally { view.close() }
    }

    @Test
    fun compactMinimalPlayerKeepsOptionsAndCanCollapseByTouch() {
        val state = PlayerState(expanded = 1f).apply { showPlayerTools = false }
        val view = scene(360, 720, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        try {
            repeat(30) { view.render(it * 16_666_667L).close() }
            fun action(label: String) = view.nodes().single {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }.boundsInRoot
            val handle = action("收起播放器")
            val more = action("更多播放操作")
            val cover = view.nodes().single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "travel-sleeve"
            }.boundsInRoot
            assertTrue(handle.height >= 48f && handle.bottom <= cover.top && handle.right <= more.left)
            view.tap("收起播放器")
            assertEquals(0f, state.expansionTarget)
        } finally { view.close() }
    }

    @Test
    fun retryingLikesOnlyReloadsTheFailedCollection() {
        val calls = mutableListOf<String>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun dailySongs() = LocalIeyRepository.dailySongs().also { calls += "daily" }
            override suspend fun personalizedPlaylists(limit: Int) =
                LocalIeyRepository.personalizedPlaylists(limit).also { calls += "recommendations" }
            override suspend fun listener() = LocalIeyRepository.listener().also { calls += "account" }
            override suspend fun recentHistory() = LocalIeyRepository.recentHistory().also { calls += "recent" }
            override suspend fun userPlaylists() = LocalIeyRepository.userPlaylists().also { calls += "lists" }
            override suspend fun likedSongs() = LocalIeyRepository.likedSongs().also {
                calls += "likes"
                if (calls.count { it == "likes" } == 1) error("offline")
            }
        }
        val state = PlayerState(repository = repo).apply { reduced = true; open("liked") }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(18) { time += 16_666_667L; view.render(time).close() }
        try {
            settle()
            val initial = calls.toList()
            assertEquals(6, initial.size)
            view.chooseItem("重试")
            settle()
            assertFalse(view.hasText("加载失败"))
            assertEquals(listOf("likes"), calls.drop(initial.size))
            state.signedIn("另一位听众")
            settle()
            assertEquals(initial.sorted(), calls.drop(initial.size + 1).sorted())
        } finally { view.close() }
    }

    @Test
    fun hostedPlayerKeepsFeedsAndLyricsAcrossRotation() = runBlocking {
        var daily = 0
        var playlists = 0
        var lyrics = 0
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun dailySongs() = LocalIeyRepository.dailySongs().also { daily++ }
            override suspend fun personalizedPlaylists(limit: Int) =
                LocalIeyRepository.personalizedPlaylists(limit).also { playlists++ }
            override suspend fun lyrics(id: ULong) = LocalIeyRepository.lyrics(id).also { lyrics++ }
        }
        val state = PlayerState(repository = repo)
        val player = launch(Dispatchers.Unconfined) { state.followPlayback(runClock = false) }
        try {
            for ((width, height) in listOf(390 to 844, 844 to 390)) {
                val view = scene(width, height, Gesture()) {
                    CompositionLocalProvider(LocalMobileUi provides true) {
                        IeyApp(state, runClock = false, playbackHosted = true)
                    }
                }
                try {
                    repeat(16) { view.render(it * 16_666_667L).close() }
                    assertEquals(listOf(1, 1, 1), listOf(daily, playlists, lyrics))
                } finally { view.close() }
            }
        } finally { player.cancel() }
    }

    @Test
    fun combinedSearchMountsVisibleSectionsAndRestoresTheLastSection() = runBlocking {
        val state = PlayerState().apply { reduced = true; openSearch(); query = "林" }
        val search = state.search
        listOf(search.songs, search.playlists, search.artists, search.albums).forEach { it.loadMore() }
        val view = scene(390, 500, Gesture()) { IeyApp(state, runClock = false) }
        var time = 0L
        fun settle() = repeat(12) { time += 100_000_000L; view.render(time).close() }
        fun headings() = view.nodes().count { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "查看全部" }
        }
        try {
            settle()
            assertTrue(headings() in 1..3)
            search.overviewScroll.requestScrollToItem(3)
            settle()
            val position = search.overviewScroll.firstVisibleItemIndex
            assertTrue(position > 0)
            state.facet = 0
            settle()
            state.facet = 4
            settle()
            assertEquals(position, search.overviewScroll.firstVisibleItemIndex)
            state.query = "海"
            assertEquals(0, state.search.overviewScroll.firstVisibleItemIndex)
        } finally { view.close() }
    }

    @Test
    fun landscapeSearchKeepsFiltersBesideTheFieldAndResultsBelow() {
        val state = PlayerState().apply { reduced = true; openSearch() }
        val view = scene(844, 390, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        try {
            repeat(16) { view.render(it * 16_666_667L).close() }
            fun bounds(tag: String) = view.nodes().first {
                it.config.getOrNull(SemanticsProperties.TestTag) == tag
            }.boundsInRoot
            val field = bounds("search-pill")
            val facet = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "综合" }
            }.boundsInRoot
            assertTrue(facet.left >= field.right && facet.center.y in field.top..field.bottom)
            assertTrue(bounds("search-results").top < field.bottom + 32f)
            view.render(300_000_000L).use { image ->
                image.encodeToData()!!.use { save("phone-search-landscape", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        } finally { view.close() }
    }

    @Test
    fun landscapeHomeShowsTheCaptionAboveTheDock() {
        val state = PlayerState().apply { reduced = true }
        val view = scene(844, 390, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        try {
            repeat(16) { view.render(it * 16_666_667L).close() }
            fun bounds(tag: String) = view.nodes().first {
                it.config.getOrNull(SemanticsProperties.TestTag) == tag
            }.boundsInRoot
            val card = bounds("daily-card-0")
            assertTrue(card.height >= 110f && card.bottom < bounds("player-surface").top)
            view.render(300_000_000L).use { image ->
                image.encodeToData()!!.use { save("phone-home-landscape", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        } finally { view.close() }
    }

    @Test
    fun shortMobilePlayersKeepTheTitleClearOfTheCoverAndExposeDismissal() {
        for ((width, height) in listOf(320 to 400, 844 to 390)) {
            val state = PlayerState(expanded = 1f).apply { reduced = true }
            val view = scene(width, height, Gesture()) {
                CompositionLocalProvider(LocalMobileUi provides true,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, 1.6f)) {
                    IeyApp(state, runClock = false)
                }
            }
            try {
                repeat(16) { view.render(it * 16_666_667L).close() }
                fun bounds(tag: String) = view.nodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag
                }.boundsInRoot
                val title = bounds("stage-title")
                assertTrue(title.height > 0 && !title.overlaps(bounds("travel-sleeve")))
                view.render(300_000_000L).use { image ->
                    image.encodeToData()!!.use { save("phone-player-$width", ImageIO.read(ByteArrayInputStream(it.bytes))) }
                }
                view.tap("收起播放器")
                assertEquals(0f, state.expansionTarget)
            } finally { view.close() }
        }
    }

    @Test
    fun desktopPlayerCentersVisibleControlsWhenDetailsChange() {
        val state = PlayerState(false, expanded = 1f, initialPositionSeconds = 94).apply {
            reduced = true
            lyricAlignment = LyricAlignment.Center
        }
        var viewport by mutableIntStateOf(850)
        val view = scene(1280, 1080, Gesture()) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(viewport.dp)) {
                    IeyApp(state, runClock = false)
                }
            }
        }
        var time = 0L
        fun action(name: String) = view.nodes().single {
            name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }.boundsInRoot
        try {
            for (height in listOf(850, 620, 1080)) {
                viewport = height
                for ((tools, credits) in listOf(true to true, false to false, true to false)) {
                    state.showPlayerTools = tools
                    state.showPlayerCredits = credits
                    repeat(12) { time += 33_333_333L; view.render(time).close() }
                    val cover = view.nodes().single {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "travel-sleeve"
                    }.boundsInRoot
                    val bottom = action("下一首").center.y + 40f
                    assertEquals(cover.top, height - bottom, 2f, "height=$height tools=$tools credits=$credits")
                    val collapse = action("收起舞台")
                    assertTrue(collapse.left > 1150 && collapse.bottom <= 60)
                    assertTrue(action("更多播放操作").right <= collapse.left)
                    if (height == 850 && tools == credits) view.render(time).use { image ->
                        image.encodeToData()!!.use { save("desktop_stage_tools_$tools", ImageIO.read(ByteArrayInputStream(it.bytes)).getSubimage(0, 0, 1280, height)) }
                    }
                }
            }
            view.tap("收起舞台")
            assertEquals(0f, state.expansionTarget)
        } finally {
            view.close()
        }
    }

    @Test
    fun desktopPlayerDisplayMenu() = desktopToolPanel("播放器显示选项", "播放器显示")

    @Test
    fun desktopPlayerShortcutMenu() = desktopToolPanel("编辑快捷按钮", "编辑快捷按钮")

    private fun desktopToolPanel(action: String, heading: String) {
        val state = PlayerState(expanded = 1f).apply { reduced = true }
        val view = scene(1280, 850, Gesture()) { IeyApp(state, runClock = false) }
        var time = 0L
        fun settle() = repeat(24) { time += 16_666_667L; view.render(time).close() }
        try {
            settle()
            view.tap("更多播放操作")
            settle()
            view.chooseItem(action)
            settle()
            assertTrue(view.hasText(heading))
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("desktop-tool-$action", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            view.chooseItem("完成")
            settle()
            assertFalse(view.hasText(heading))
        } finally { view.close() }
    }

    @Test
    fun calibrateLyricsFromPlayback() = runBlocking {
        val state = PlayerState(expanded = 1f).apply { reduced = true }
        state.loadDaily()
        state.loadLyrics(state.track!!.id)
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(20) { time += 16_666_667L; view.render(time).close() }
        try {
            settle()
            view.tap("更多播放操作")
            settle()
            view.chooseItem("校准歌词")
            settle()
            view.chooseItem("提前")
            settle()
            assertEquals(-200L, state.lyricOffset)
            view.chooseItem("重置")
            settle()
            assertEquals(0L, state.lyricOffset)
            view.chooseItem("延后")
            assertEquals(200L, state.lyricOffset)
        } finally {
            view.close()
        }
    }

    @Test
    fun editPlayerShortcutsAndKeepRemovedActionsAvailable() {
        val state = PlayerState(expanded = 1f)
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(40) { time += 16_666_667L; view.render(time).close() }
        fun button(label: String): SemanticsNode = view.nodes().single {
            label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }
        fun click(label: String) {
            val point = button(label).boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Touch)
            settle()
        }
        try {
            settle()
            view.tap("更多播放操作")
            settle()
            view.chooseItem("编辑快捷按钮")
            settle()
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("player_shortcut_editor", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            val start = button("将歌词视图移到更多").boundsInRoot.center
            val end = button("将喜欢移到更多").boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, start, type = PointerType.Touch)
            for (i in 1..12) {
                view.sendPointerEvent(PointerEventType.Move, start + (end - start) * (i / 12f), type = PointerType.Touch)
                time += 16_666_667L
                view.render(time).close()
            }
            view.sendPointerEvent(PointerEventType.Release, end, type = PointerType.Touch)
            settle()
            assertEquals(PlayerTool.Lyrics, state.playerTools.first())
            // A fast drag can cross an entire slot before the first move event.
            view.sendPointerEvent(PointerEventType.Press, end, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Move, start, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, start, type = PointerType.Touch)
            settle()
            assertEquals(PlayerTool.defaults, state.playerTools)
            click("将歌曲评论移到更多")
            assertEquals(PlayerTool.defaults, state.playerTools)
            fun drag(from: String, to: String, right: Boolean = false) {
                val a = button(from).boundsInRoot.center
                val bounds = button(to).boundsInRoot
                val b = if (right) Offset(bounds.right - 4f, bounds.center.y) else bounds.center
                view.sendPointerEvent(PointerEventType.Press, a, type = PointerType.Touch)
                view.sendPointerEvent(PointerEventType.Move, b, type = PointerType.Touch)
                view.sendPointerEvent(PointerEventType.Release, b, type = PointerType.Touch)
                settle()
            }
            drag("将歌曲评论移到更多", "添加音质到工具栏")
            drag("添加音质到工具栏", "将待播队列移到更多", right = true)
            view.chooseItem("完成")
            settle()
            assertEquals(listOf(PlayerTool.Favorite, PlayerTool.Lyrics, PlayerTool.Queue, PlayerTool.Info), state.playerTools)
            assertTrue(button("喜欢这首歌").boundsInRoot.left < button("切换歌词").boundsInRoot.left)
            button("音质")
            view.tap("更多播放操作")
            settle()
            assertTrue(view.hasText("歌曲评论"))
            assertFalse(view.hasText("音质"))
        } finally { view.close() }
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
                        if (stageAction == "音质") {
                            tap("更多播放操作")
                            repeat(25) { render((it + 3) * 16_666_667L).close() }
                            chooseItem(stageAction)
                        } else tap(stageAction)
                    }
                },
                settleFrames = if (stageAction != null) 32 else 2,
                verify = {
                    if (stageAction == "音质") {
                        assertFalse(hasText("当前音质"))
                        assertTrue(hasText("SQ 无损"))
                        assertFalse(hasText("完整曲目"))
                        assertFalse(hasText("仅限试听"))
                        assertFalse(hasText("试听 0:30–1:00"))
                    }
                    if (stageAction == "点按封面查看歌词") assertTrue(state.lyrics)
                    if (p == 1f && stageAction != "音质") {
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
                            val column = (minOf(w, 1240) - 64) / 2f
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
                                "更多播放操作" to 48,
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
                            assertTrue(title.positionInRoot.x >= next.boundsInRoot.left)
                            assertTrue(title.positionInRoot.x + title.size.width <= next.boundsInRoot.right + 1f)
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
                            assertEquals(canvas.bottom, viewport.bottom)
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
                        verifyPlaylistColumns(w < 600)
                    }
                },
            ) {
                CompositionLocalProvider(LocalMobileUi provides (w < 600)) { IeyApp(state, runClock = false) }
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

    private fun ImageComposeScene.verifyPlaylistColumns(compact: Boolean = false): Int {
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
        if (compact) assertTrue(labels("3:49").isEmpty(), "手机曲目行应让出时长列")
        if (width >= 840) {
            val time = labels("3:49").single().boundsInRoot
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
    fun searchSuggestionsStayWithInputAndKeepFacetIds() = runBlocking {
        val repo = object : IeyRepository by LocalIeyRepository, SearchSuggestions {
            override suspend fun searchTerms(query: String) = if (query.isEmpty()) emptyList() else listOf(query, "青苔与石", "青苔与石", "青山")
            override suspend fun searchArtists(keywords: String, offset: Int, limit: Int) =
                LocalIeyRepository.searchArtists("", offset, limit)
        }
        val state = PlayerState(root = Tab.Search, repository = repo).apply { reduced = true }
        val view = scene(1280, 820, Gesture(), context = coroutineContext.minusKey(kotlinx.coroutines.Job)) {
            IeyApp(state, runClock = false)
        }
        suspend fun settle() = repeat(20) { view.render(System.nanoTime()).close(); kotlinx.coroutines.delay(20) }
        fun snapshot(name: String) = view.render(System.nanoTime()).use { image ->
            image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
        }
        fun popup() = view.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "search-suggestions" }
        try {
            settle()
            assertEquals(4, state.facet)
            val input = view.nodes().single { SemanticsActions.SetText in it.config }
            assertTrue(input.config[SemanticsActions.RequestFocus].action!!.invoke())
            assertTrue(input.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("青")))
            settle()
            val menu = assertNotNull(popup())
            assertEquals(input.boundsInRoot.width, menu.boundsInRoot.width, 2f)
            val history = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "history-controls" }
            val canvas = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "content-canvas" }
            assertTrue(history.boundsInWindow.left >= canvas.boundsInWindow.left)
            assertTrue(history.boundsInWindow.right < input.boundsInWindow.left)
            assertEquals(input.boundsInWindow.bottom, menu.boundsInWindow.top, 2f)
            snapshot("search-suggestions")
            val point = menu.subtree().single {
                it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == "青山"
            }.boundsInWindow.center
            view.sendPointerEvent(PointerEventType.Press, point)
            view.sendPointerEvent(PointerEventType.Release, point)
            settle()
            assertEquals("青山", state.query)
            assertNull(popup())
            snapshot("search-overview")
            view.chooseItem("歌手")
            settle()
            assertEquals(2, state.facet)
            snapshot("search-artists")
            view.chooseItem("单曲")
            assertEquals(0, state.facet)
        } finally { view.close() }
    }

    @Test
    fun musicalPausesFollowAlignmentAndPlayheadWhileKeepingTheirAccessibleLabel() {
        for ((alignment, middle) in listOf(LyricAlignment.Left to 18, LyricAlignment.Center to 60, LyricAlignment.Right to 102)) {
            for ((progress, lit) in listOf(-1f to 0, 0f to 1, .5f to 2, .9f to 3)) {
                val image = frame(120, 24, verify = {
                    assertFalse(hasText("间奏"))
                    assertTrue(nodes().any { "间奏" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                }) {
                    MusicalPause("间奏", Modifier.fillMaxWidth(), alignment.alignment, 1f, Color.Gray, Color.Red) { progress }
                }
                repeat(3) { index ->
                    val expected = if (index < lit) Color.Red else Color.Gray
                    assertEquals(expected.toArgb(), image.getRGB(middle + (index - 1) * 14, 12))
                }
            }
        }
    }

    @Test
    fun phoneSettingsDescribeRomanizationWithoutTranslation() {
        val state = PlayerState().apply {
            reduced = true
            lyricSize = LyricSize.Large
            lyricAlignment = LyricAlignment.Center
            lyricRomanization = true
            lyricTranslations = false
            open("settings")
        }
        save("phone-lyric-summary", frame(390, 844, settleFrames = 12, verify = {
            assertTrue(hasText("大字号　居中　音译"))
        }) { IeyApp(state, runClock = false) })
        state.open("settings/lyrics")
        save("phone-lyric-preview-large", frame(320, 800, settleFrames = 12, verify = {
            fun layout(text: String): TextLayoutResult {
                val node = nodes().single { item ->
                    item.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
                }
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
                return layouts.single()
            }
            assertEquals(2, layout("僕の歌を\n笑わないで").lineCount)
            assertEquals(2, layout("bo ku no u ta wo\nwa ra wa na i de").lineCount)
            assertEquals(1, layout("僕は　僕は　僕は").lineCount)
            val style = layout("bo ku fa bo ku fa bo ku fa").layoutInput.style
            assertEquals(20f * LyricSize.Large.scale, style.lineHeight.value, .01f)
            assertEquals(androidx.compose.ui.text.style.TextAlign.Center, style.textAlign)
            assertFalse(hasText("我啊、我啊、我啊"))
        }) { IeyApp(state, runClock = false) })
    }

    @Test
    fun lyricPreviewKeepsTheSampleDuringPlayback() = runBlocking {
        val state = PlayerState().apply { reduced = true; lyricRomanization = true }
        state.loadDaily()
        state.loadLyrics(state.track!!.id)
        state.open("settings/lyrics")
        frame(1280, 920, verify = {
            assertTrue(hasText("僕の歌を笑わないで"))
            assertTrue(hasText("bo ku fa bo ku fa bo ku fa"))
            assertFalse(hasText("使用示例"))
        }) { IeyApp(state, runClock = false) }
        Unit
    }

    @Test
    fun lyricPreviewTracksAlignmentAndSupportingLinesWithoutPlayback() {
        val empty = object : IeyRepository by LocalIeyRepository {
            override suspend fun dailySongs() = emptyList<TrackSummary>()
        }
        val state = PlayerState(repository = empty).apply { reduced = true; open("settings/lyrics") }
        val view = scene(1280, 920, Gesture()) { IeyApp(state, runClock = false) }
        try {
            for (alignment in LyricAlignment.entries) {
                state.lyricAlignment = alignment
                state.lyricTranslations = alignment != LyricAlignment.Right
                state.lyricRomanization = alignment == LyricAlignment.Center
                repeat(16) { view.render(System.nanoTime()).close() }
                val line = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "lyric-preview-line" }
                val layouts = mutableListOf<TextLayoutResult>()
                line.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
                val layout = layouts.single()
                val left = layout.getLineLeft(0)
                val right = layout.getLineRight(0)
                when (alignment) {
                    LyricAlignment.Left -> assertEquals(0f, left, 1f)
                    LyricAlignment.Center -> assertEquals(layout.size.width.toFloat(), left + right, 2f)
                    LyricAlignment.Right -> assertEquals(layout.size.width.toFloat(), right, 1f)
                }
                assertTrue(view.hasText("僕の歌を笑わないで"))
                assertTrue(view.hasText("僕は　僕は　僕は"))
                assertEquals(state.lyricTranslations, view.hasText("请不要嘲笑我的歌"))
                assertEquals(state.lyricTranslations, view.hasText("我啊、我啊、我啊"))
                assertEquals(state.lyricRomanization, view.hasText("bo ku no u ta wo wa ra wa na i de"))
                assertEquals(state.lyricRomanization, view.hasText("bo ku fa bo ku fa bo ku fa"))
                view.render(System.nanoTime()).use { image ->
                    image.encodeToData()!!.use { save("lyrics-preview-${alignment.name}", ImageIO.read(ByteArrayInputStream(it.bytes))) }
                }
            }
        } finally { view.close() }
    }

    @Test
    fun palettePickerChangesStyleAndKeepsTheSource() {
        val state = PlayerState().apply { reduced = true; open("settings") }
        val view = scene(1280, 920, Gesture()) { IeyApp(state, runClock = false) }
        try {
            val source = state.appPalette
            repeat(12) { view.render(System.nanoTime()).close() }
            fun styleRows() = PaletteStyle.entries.map { style ->
                view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "palette-style-${style.name}" }
            }
            assertEquals(2, styleRows().map { it.boundsInRoot.top }.distinct().size)
            for (style in listOf(PaletteStyle.Expressive, PaletteStyle.Cmf)) {
                repeat(16) { view.render(System.nanoTime()).close() }
                val item = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "palette-style-${style.name}" }
                assertTrue(item.config[SemanticsActions.OnClick].action!!.invoke())
                assertEquals(style, state.paletteStyle)
                assertEquals(source, state.appPalette)
                if (style == PaletteStyle.Expressive) {
                    repeat(12) { view.render(System.nanoTime()).close() }
                    view.render(System.nanoTime()).use { image ->
                        image.encodeToData()!!.use { save("palette-options", ImageIO.read(ByteArrayInputStream(it.bytes))) }
                    }
                }
            }
        } finally { view.close() }
    }

    @Test
    fun narrowPaletteChoicesStayVisibleAndReadable() {
        for ((width, scale) in listOf(390 to 1f, 320 to 1.6f)) {
            val state = PlayerState(false).apply { open("settings/appearance") }
            save("palette-$width", frame(width, if (width == 390) 844 else 1100, settleFrames = 16, verify = {
                val options = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("palette-style-") == true }
                val swatches = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("base-palette-") == true }
                assertEquals(AppPalette.entries.size, swatches.size)
                assertTrue(swatches.all { it.boundsInRoot.width >= 48f && it.boundsInRoot.height >= 48f })
                assertEquals(PaletteStyle.entries.size, options.size)
                for (option in options) {
                    assertTrue(option.boundsInRoot.width >= 48f && option.boundsInRoot.height >= 48f)
                    val layouts = mutableListOf<TextLayoutResult>()
                    option.subtree().forEach { it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) }
                    val text = layouts.single()
                    assertTrue(text.lineCount == 1 && !text.isLineEllipsized(0) &&
                        text.getLineEnd(0) == text.layoutInput.text.length &&
                        text.getLineRight(0) <= text.size.width + 1f && text.getLineBottom(0) <= text.size.height + 1f,
                        "$width ${text.layoutInput.text} ${text.size} ${text.getLineRight(0)} x ${text.getLineBottom(0)}")
                }
            }) {
                CompositionLocalProvider(LocalMobileUi provides true,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, scale)) {
                    IeyApp(state, runClock = false)
                }
            })
        }
    }

    @Test
    fun blackThemeKeepsThePaletteAndOnlyChangesDarkMode() {
        val state = PlayerState().apply { open("settings"); highContrastDark = true }
        save("settings-black", frame(1280, 900, settleFrames = 16, verify = {
            assertTrue(hasText("高对比度深色主题"))
            assertTrue(hasText("跟随系统"))
        }) { IeyApp(state, runClock = false) })
        for (style in PaletteStyle.entries) {
            val palette = state.appPalette.palette
            assertSame(ambientScheme(palette, false, style), ambientScheme(palette, false, style, true))
            val black = ambientScheme(palette, true, style, true)
            assertEquals(Color.Black, black.surface)
            assertEquals(Color.Black, black.surfaceContainerLow)
            assertTrue(contrast(black.onSurface, black.surface) >= 7f)
            assertTrue(contrast(black.onPrimary, black.primary) >= 4.5f)
        }
    }

    @Test
    fun desktopSettingsKeepsOneNavigationLabelPerCategory() {
        val state = PlayerState().apply { open("settings") }
        save("settings-wide", frame(1280, 820, verify = {
            assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" })
            assertFalse(hasText("偏好设置"))
        }) { IeyApp(state, runClock = false) })
    }

    @Test
    fun desktopListeningOverviewAndTallLyrics() {
        val stats = PlayerState().apply { open("stats") }
        save("desktop_stats_overview", frame(1440, 900, settleFrames = 12) { IeyApp(stats, runClock = false) })
        val repository = object : IeyRepository by LocalIeyRepository {
            override suspend fun lyrics(id: ULong) = LyricDocument(List(32) { i ->
                val phrases = listOf("The last train leaves the coast" to "末班车驶离海岸",
                    "Windows catch the evening light" to "车窗映着暮色",
                    "We follow the river home" to "我们沿河回家",
                    "The moon rises over the bridge" to "月亮升上桥头")
                val (line, translation) = phrases[i % phrases.size]
                LyricLine(i * 4000L, 4000L, line, emptyList(), translation)
            })
        }
        val player = PlayerState(expanded = 1f, initialPositionSeconds = 94, repository = repository).apply {
            lyricAlignment = LyricAlignment.Center
            lyricTranslations = true
        }
        save("desktop_tall_lyrics", frame(1920, 1050, settleFrames = 12, verify = {
            val lyrics = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "lyric-stack" }
            assertTrue(lyrics.boundsInRoot.height > 800f)
        }) { IeyApp(player, runClock = false) })
    }

    @Test
    fun desktopHistoryStaysInTheToolbar() {
        for (width in listOf(1000, 1680)) {
            for ((route, header) in listOf("list/9000" to "playlist-title", "album/6002" to "album-cover", "artist/1" to "artist-header")) {
                val player = PlayerState().apply { open(route) }
                frame(width, 900, verify = {
                    assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == header }, route)
                    val canvas = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "content-canvas" }
                    fun navigation(label: String) = nodes().single {
                        label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    }.boundsInRoot
                    val back = navigation("返回")
                    val forward = navigation("前进")
                    assertTrue(back.bottom <= canvas.boundsInRoot.top)
                    assertEquals(31f, back.center.y, .5f)
                    assertEquals(back.center.y, forward.center.y)
                    assertTrue(forward.left >= back.right)
                }) { IeyApp(player, runClock = false) }
            }
        }
    }

    @Test
    fun toolbarRestoresForwardScrollAboveFloatingDock() {
        val s = PlayerState().apply { open("list/9000") }
        val view = scene(1100, 630, Gesture()) { IeyApp(s, runClock = false) }
        var time = 0L
        fun settle() = repeat(36) { time += 25_000_000L; view.render(time).close() }
        fun list() = view.nodes().first { SemanticsProperties.VerticalScrollAxisRange in it.config &&
            it.boundsInRoot.width > 500f }
        fun offset() = list().config[SemanticsProperties.VerticalScrollAxisRange].value()
        try {
            settle()
            list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, 5000f)
            settle()
            val before = offset()
            assertTrue(before > 0f)
            view.tap("返回")
            settle()
            assertTrue(s.canGoForward)
            view.tap("前进")
            settle()
            assertEquals(before, offset(), 1f)
        } finally { view.close() }
    }

    @Test
    fun desktopHistoryRestoresVisitsAcrossTabsAndDiscardsBranches() {
        val s = PlayerState(root = Tab.Home).apply { desktopHistory = true }
        s.open("album/6002")
        val album = s.currentVisit
        s.selectTab(Tab.Search)
        s.open("artist/1")
        val artist = s.currentVisit
        s.goBack()
        s.goBack()
        assertTrue(s.currentVisit === album)
        s.goForward()
        s.goForward()
        assertTrue(s.currentVisit === artist)
        s.goBack()
        s.open("list/9000")
        assertFalse(s.canGoForward)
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
    fun playbackColorFollowsTheTrackInsideAnUnrelatedDetailTheme() {
        val player = PlayerState().apply { appPalette = AppPalette.Apricot }
        val songs = runBlocking { LocalIeyRepository.dailySongs() }
        val page = ambientScheme(AppPalette.Iris.palette, true)
        var row = Color.Transparent
        var title = Color.Transparent
        var dock = Color.Transparent
        var navigation = Color.Transparent
        val view = scene(80, 80, Gesture()) {
            IeyTheme(player.appPalette.palette, true, reducedMotion = true) {
                navigation = MaterialTheme.colorScheme.primary
                ProvidePlayback(player.playbackPalette, true) {
                    SurfaceTheme(page) {
                        row = currentSongColor()
                        title = playbackScheme.primary
                        assertEquals(page.primary, MaterialTheme.colorScheme.primary)
                    }
                    PlaybackTheme { dock = MaterialTheme.colorScheme.primary }
                }
            }
        }
        var time = 0L
        fun verify(expected: AmbientPalette) {
            repeat(5) { time += 250_000_000L; view.render(time).close() }
            val song = ambientScheme(expected, true)
            assertEquals(ambientScheme(AppPalette.Apricot.palette, true).primary, navigation)
            assertEquals(song.primary, dock)
            assertEquals(dock, title)
            assertEquals(selectionSurface(song.surfaceContainer, song.primary), row)
        }
        try {
            for ((index, palette) in listOf(AppPalette.Ocean, AppPalette.Bamboo).withIndex()) {
                player.play(songs[index], songs)
                player.cacheTrackPalette(songs[index].sleeve, palette.palette)
                verify(palette.palette)
            }
            player.style = BackgroundStyle.PureTheme
            verify(AppPalette.Apricot.palette)
        } finally {
            view.close()
        }
    }

    @Test
    fun artistAndPlayerShareOfficialArtworkSampling() {
        val blue = Color(0xff467eb7)
        fun sample(color: Color) = extractAmbientPalette(androidx.compose.ui.graphics.painter.ColorPainter(color))
        val palette = assertNotNull(sample(blue))
        assertEquals(listOf(blue), palette.colors)
        assertNull(sample(Color.Transparent))

        val orange = Color(0xfff0a339)
        val split = object : androidx.compose.ui.graphics.painter.Painter() {
            override val intrinsicSize = androidx.compose.ui.geometry.Size(32f, 32f)
            override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() {
                drawRect(blue)
                drawRect(orange, size = androidx.compose.ui.geometry.Size(size.width * .375f, size.height))
            }
        }
        assertEquals(setOf(blue, orange), assertNotNull(extractAmbientPalette(split)).colors.toSet())
        assertNotEquals(artistPhotoColors(palette, true).panel, artistPhotoColors(palette, false).panel)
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
                        trackIds = if (offset == 0) tracks.map { it.id } else null,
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
            val titleWidths = mutableSetOf<Int>()
            var sample = 0
            for (frame in 1..160) {
                advance()
                scene.verifyPlayerGeometry()
                // The layer scales during travel, but text should keep its measured width.
                scene.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "stage-title" }
                    ?.let { titleWidths.add(it.size.width) }
                if ((height() - startHeight) / (844f - startHeight) >= targets[sample]) {
                    expand += capture()
                    if (++sample == targets.size) break
                }
            }
            assertEquals(5, expand.size)
            assertEquals(1, titleWidths.size, "展开期间标题应保持同一排版宽度")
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
    fun repliesStayUnderTheirTargetAndKeepDrafts() {
        val parent = SongComment(11u, "林夏", "这首歌的前奏很好听。", 390, 1672099200000, null, replyCount = 1)
        val reply = SongComment(12u, "小舟", "我也喜欢这里的吉他。", 5, 1672531200000, null)
        val sent = mutableListOf<Pair<ULong?, String>>()
        var fail = true
        val repo = object : IeyRepository by LocalIeyRepository, CommentEditor {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun comments(id: ULong, latest: Boolean, page: Int, cursor: String) =
                CommentPage(listOf(parent), 1, false, null)
            override suspend fun commentReplies(id: ULong, parent: ULong, afterMs: Long?) =
                CommentPage(listOf(reply), 1, false, null)
            override suspend fun changeComment(owner: ULong, song: ULong, comment: ULong?, action: String, content: String) {
                assertEquals("post", action)
                if (fail) error("simulated failure")
                sent += comment to content
            }
        }
        val state = PlayerState(repository = repo).apply {
            reduced = true
            val song = runBlocking { repo.dailySongs().first() }
            play(song, listOf(song), "daily")
        }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(14) { time += 33_333_333L; view.render(time).close() }
        fun tag(name: String) = view.nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        fun click(node: SemanticsNode?) {
            val button = generateSequence(assertNotNull(node)) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            settle()
        }
        fun send() = click(view.nodes().single { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "发送" }
        })
        fun type(text: String) {
            assertTrue(tag("comment-editor")!!.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            settle()
        }
        try {
            settle()
            view.tap("歌曲操作")
            settle()
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("phone-song-actions", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            view.chooseItem("歌曲评论")
            settle()
            assertEquals(state.track?.id, state.commentsTrack?.id)
            click(tag("reply-11"))
            assertTrue(tag("comment-editor")!!.boundsInRoot.top >= tag("comment-content-11")!!.boundsInRoot.bottom)
            type("给主楼")
            click(tag("open-replies-11"))
            assertFalse(view.hasText("回复这条评论"))
            click(tag("reply-11"))
            assertEquals("给主楼", tag("comment-editor")!!.config[SemanticsProperties.EditableText].text)
            click(tag("reply-12"))
            assertTrue(tag("comment-editor")!!.boundsInRoot.top >= tag("comment-content-12")!!.boundsInRoot.bottom)
            type("给小舟")
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("inline-reply", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            send()
            assertEquals("给小舟", tag("comment-editor")!!.config[SemanticsProperties.EditableText].text)
            fail = false
            send()
            assertNull(tag("comment-editor"))
            click(tag("reply-11"))
            send()
            view.tap("返回评论列表")
            settle()
            view.tap("写评论")
            settle()
            type("新评论")
            assertTrue(tag("comment-editor")!!.config[SemanticsActions.SetSelection].action!!.invoke(1, 1, false))
            settle()
            view.tap("表情")
            settle()
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("comment-picker", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            click(tag("insert-emoticon-大笑"))
            view.chooseItem("发布")
            settle()
            assertNull(tag("comment-editor"))
            assertEquals(listOf<Pair<ULong?, String>>(12uL to "给小舟", 11uL to "给主楼", null to "新[大笑]评论"), sent)
        } finally { view.close() }
    }

    @Test
    fun feedbackStaysInsideControlsWhileEdgesRemainClickable() {
        val clicks = mutableListOf<String>()
        val view = scene(248, 160, Gesture()) {
            IeyTheme(remember { PlayerState().appPalette.palette }, true) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    IeyMenuItem(text = { Label("歌曲评论") }, modifier = Modifier.testTag("menu"),
                        onClick = { clicks += "menu" })
                    QuietIconButton({ clicks += "icon" }, Modifier.size(48.dp).testTag("icon")) { Symbol(Glyph.More) }
                    InlineAction({ clicks += "link" }, Modifier.fillMaxWidth().testTag("link")) { Label("歌手") }
                }
            }
        }
        var time = 0L
        fun capture(): BufferedImage {
            repeat(20) { time += 20_000_000L; view.render(time).close() }
            return view.render(time).use { image ->
                image.encodeToData()!!.use { ImageIO.read(ByteArrayInputStream(it.bytes)) }
            }
        }
        try {
            for (tag in listOf("menu", "icon", "link")) {
                view.sendPointerEvent(PointerEventType.Move, Offset(240f, 156f), type = PointerType.Mouse)
                val idle = capture()
                val bounds = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
                assertTrue(bounds.height >= 48f)
                val edge = bounds.topLeft + Offset(1f, 1f)
                for (type in listOf(PointerEventType.Move, PointerEventType.Press)) {
                    view.sendPointerEvent(type, edge, type = PointerType.Mouse)
                    val active = capture()
                    save("feedback-$tag-$type", active)
                    var changed = 0
                    // Press moves keyboard focus away from the previous row.
                    for (y in bounds.top.toInt() until bounds.bottom.toInt()) for (x in 0 until active.width) {
                        if (idle.getRGB(x, y) == active.getRGB(x, y)) continue
                        changed++
                        val inside = when (tag) {
                            "menu" -> x in 6..241 && y in 2..45
                            "icon" -> x in 6..41 && y - bounds.top in 6f..41f
                            else -> x < 80 && y - bounds.top in 8f..39f
                        }
                        assertTrue(inside, "$tag $type escaped at $x,$y")
                    }
                    assertTrue(changed > 100, "Missing $tag $type feedback")
                }
                view.sendPointerEvent(PointerEventType.Release, edge, type = PointerType.Mouse)
                capture()
            }
            assertEquals(listOf("menu", "icon", "link"), clicks)
        } finally { view.close() }
    }

    @Test
    fun slowQualityLookupKeepsParentStableAndReusesResults() {
        val result = kotlinx.coroutines.CompletableDeferred<Set<Quality>>()
        var calls = 0
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun songQualities(id: ULong): Set<Quality> {
                calls++
                return result.await()
            }
        }
        val song = runBlocking { repo.dailySongs().first() }
        val state = PlayerState(repository = repo).apply { reduced = true; play(song, listOf(song), "daily") }
        val view = scene(1280, 850, Gesture()) { IeyApp(state, runClock = false) }
        var time = 0L
        fun settle() = repeat(25) { time += 16_666_667L; view.render(time).close() }
        fun bounds(tag: String) = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
        try {
            settle()
            view.tap("歌曲操作")
            settle()
            val parent = bounds("song-actions")
            val qualityItem = view.nodes().first { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "音质" }
            }
            view.sendPointerEvent(PointerEventType.Move, qualityItem.boundsInRoot.center, type = PointerType.Mouse)
            settle()
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("song-menu-hover", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            assertEquals(1, calls)
            view.chooseItem("音质")
            settle()
            assertEquals(parent, bounds("song-actions"))
            assertFalse(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "audio-info-panel" })
            result.complete(setOf(Quality.Standard, Quality.Lossless))
            settle()
            assertTrue(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "audio-info-panel" })
            assertEquals(parent.width, bounds("song-actions").width)
            view.sendPointerEvent(PointerEventType.Press, Offset(4f, 4f))
            view.sendPointerEvent(PointerEventType.Release, Offset(4f, 4f))
            settle()
            view.tap("歌曲操作")
            settle()
            view.chooseItem("音质")
            settle()
            assertTrue(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "audio-info-panel" })
            assertEquals(1, calls)
        } finally { result.cancel(); view.close() }
    }

    @Test
    fun qualityPanelShowsOnlyRecordedLevelsAndKeepsSizeWithFormat() {
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun songQualities(id: ULong) = setOf(Quality.Standard, Quality.Lossless)
            override suspend fun streamInfo(id: ULong, quality: Quality) =
                LocalIeyRepository.streamInfo(id, Quality.Lossless).copy(
                    format = StreamFormat("FLAC", 44100, 914000, 22000000))
        }
        val song = runBlocking { repo.dailySongs().first() }
        for (width in listOf(390, 1280)) {
            val state = PlayerState(repository = repo).apply {
                reduced = true
                play(song, listOf(song), "daily")
            }
            val image = frame(width, 850, afterLayout = { tap("歌曲操作"); repeat(25) { render((it + 3) * 16_666_667L).close() }; chooseItem("音质") }, settleFrames = 12, verify = {
                val panel = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "audio-info-panel" }
                fun label(text: String) = panel.subtree().firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
                }
                assertNull(label("当前音质"))
                val active = panel.subtree().single { it.config.getOrNull(SemanticsProperties.Selected) == true }
                assertTrue(assertNotNull(label(Quality.Lossless.label)).boundsInRoot.center in active.boundsInRoot)
                assertNull(label("FLAC"))
                val size = assertNotNull(label("22 MB")).boundsInRoot
                assertEquals(assertNotNull(label("音质")).boundsInRoot.center.y, size.center.y, 1f)
                assertNull(label("切换并设为首选"))
                assertNotNull(label("标准"))
                assertNotNull(label("黑胶 VIP"))
                assertNull(label("Hi-Res"))
                assertNull(label("专辑"))
                assertTrue(assertNotNull(label("22 MB")).boundsInRoot.top <
                    assertNotNull(label("标准")).boundsInRoot.top)
                for (action in listOf("返回歌曲操作", "展开音频参数")) {
                    val target = nodes().single {
                        action in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    }
                    assertTrue(target.boundsInRoot.height >= 48f)
                }
                tap("展开音频参数")
                repeat(12) { render(3_000_000_000L + it * 16_666_667L).close() }
                assertTrue(hasText("FLAC") && hasText("44.1 kHz") && hasText("914 kbps"))
                render(3_250_000_000L).use { frame ->
                    frame.encodeToData()!!.use { save("quality-details-$width", ImageIO.read(ByteArrayInputStream(it.bytes))) }
                }
                tap("收起音频参数")
                repeat(12) { render(3_300_000_000L + it * 16_666_667L).close() }
                assertFalse(hasText("FLAC"))
            }) { IeyApp(state, runClock = false) }
            save("quality-$width", image)
        }
    }

    @Test
    fun miniPlayerSwipesOnlyCommitOnReleaseAndPreserveTapAndVerticalDrag() {
        val songs = runBlocking { LocalIeyRepository.dailySongs().take(3) }
        val state = PlayerState().apply { play(songs[1], songs, "daily") }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun advance(count: Int = 36) = repeat(count) { time += 16_666_667L; view.render(time).close() }
        fun point() = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "dock-title"
        }.boundsInRoot.center
        fun event(type: PointerEventType, at: Offset, frames: Int = 2) {
            view.sendPointerEvent(type, at, type = PointerType.Touch, timeMillis = time / 1_000_000L)
            advance(frames)
        }
        fun drag(delta: Offset, inspect: () -> Unit = {}) {
            val start = point()
            event(PointerEventType.Press, start)
            for (step in 1..5) event(PointerEventType.Move, start + delta * (step / 5f))
            inspect()
            event(PointerEventType.Release, start + delta)
            advance(60)
        }
        try {
            advance()
            drag(Offset(-100f, 0f)) {
                assertEquals(songs[1].id, state.track?.id)
                assertTrue(view.hasText("下一首"))
                view.render(time).use { image ->
                    image.encodeToData()!!.use { save("phone-swipe-next", ImageIO.read(ByteArrayInputStream(it.bytes))) }
                }
            }
            assertEquals(songs[2].id, state.track?.id)
            assertEquals(0f, state.expansionTarget)
            drag(Offset(32f, 0f))
            assertEquals(songs[2].id, state.track?.id)
            drag(Offset(100f, 0f)) { assertTrue(view.hasText("上一首")) }
            assertEquals(songs[1].id, state.track?.id)
            // A short, fast flick should work even below the distance threshold.
            val flick = point()
            event(PointerEventType.Press, flick, 1)
            event(PointerEventType.Move, flick - Offset(25f, 0f), 1)
            event(PointerEventType.Move, flick - Offset(51f, 0f), 1)
            event(PointerEventType.Release, flick - Offset(51f, 0f))
            advance(60)
            assertEquals(songs[2].id, state.track?.id)
            state.changePlaybackMode(PlaybackMode.InOrder)
            drag(Offset(-100f, 0f)) { assertFalse(view.hasText("下一首")) }
            assertEquals(songs[2].id, state.track?.id)
            drag(Offset(100f, 0f))
            drag(Offset(8f, -310f))
            assertEquals(songs[1].id, state.track?.id)
            assertEquals(1f, state.expansionTarget)
            state.expansionTarget = 0f
            advance(90)
            val tap = point()
            event(PointerEventType.Press, tap)
            event(PointerEventType.Release, tap)
            assertEquals(1f, state.expansionTarget)
        } finally { view.close() }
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
    fun wideHomeRestoresScrollAfterTabContentIsRebuilt() {
        val state = PlayerState()
        val surface = scene(1100, 660, Gesture()) { IeyApp(state, runClock = false) }
        var nanos = 0L
        fun advance() = repeat(60) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            nanos += 8_333_333L
            surface.render(nanos).close()
        }
        fun tagged(name: String) = surface.nodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == name
        }
        fun offset() = assertNotNull(tagged("home-scroll")).config[SemanticsProperties.VerticalScrollAxisRange].value()
        try {
            advance()
            assertNotNull(tagged("home-scroll")).config[SemanticsActions.ScrollBy].action!!.invoke(0f, 300f)
            advance()
            val before = offset()
            assertTrue(before > 0f)
            state.selectTab(Tab.Discover)
            // Let the outgoing Home spring finish so this exercises restoration,
            // independently of the fast reversal that can reuse the existing page.
            repeat(3) { advance() }
            assertNull(tagged("home-scroll"))
            state.selectTab(Tab.Home)
            advance()
            assertNull(tagged("route-Discover"))
            assertEquals(before, offset(), 1f)
        } finally {
            surface.close()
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
                fun sample(progress: Float): Float {
                    back.progress(progress)
                    advance(4)
                    return abs(assertNotNull(x("daily")))
                }
                val early = sample(.1f)
                val middle = sample(.45f)
                val late = sample(.8f)
                val reversed = sample(.45f)
                assertTrue(early < middle && middle < late, "返回途中应持续位移 $early $middle $late")
                assertEquals(middle, reversed, 3f, "手指回到相同位置时，页面也应回到相同位置")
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
            for (progress in listOf(.1f, .5f, .9f, .65f)) {
                back.progress(progress)
                advance(3)
                assertEquals(844f + (origin.height - 844f) * progress, dock().height, 2f)
            }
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
    fun compactRecommendationsRecoverTogetherAndLongListsOnlyComposeVisibleRows() {
        var offline = true
        val songsReady = CompletableDeferred<Unit>()
        val listsReady = CompletableDeferred<Unit>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun dailySongs(): List<TrackSummary> {
                if (offline) throw IOException()
                songsReady.await()
                return LocalIeyRepository.dailySongs()
            }
            override suspend fun personalizedPlaylists(limit: Int): List<PlaylistSummary> {
                if (offline) throw IOException()
                listsReady.await()
                return LocalIeyRepository.personalizedPlaylists(limit)
            }
            override suspend fun newSongs(): List<TrackSummary> {
                val song = dailySongs().first()
                return List(300) { song.copy(id = (9000 + it).toULong(), name = "新歌 $it") }
            }
        }
        val player = PlayerState(repository = repo)
        val view = scene(390, 844, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun settle() = repeat(32) { time += 16_666_667L; view.render(time).close() }
        try {
            settle()
            fun libraryBounds() = view.nodes().single {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == "打开音乐库" }
            }.boundsInRoot
            val initial = libraryBounds()
            offline = false
            view.chooseItem("重试")
            settle()
            assertTrue(view.hasText("正在加载推荐"))
            assertEquals(initial, libraryBounds())
            songsReady.complete(Unit)
            settle()
            assertFalse(view.hasText("打开音乐库"))
            assertTrue(player.daily.isNotEmpty())
            listsReady.complete(Unit)
            settle()
            assertFalse(view.hasText("打开音乐库"))
            assertTrue(player.daily.isNotEmpty() && player.playlists.isNotEmpty())
            player.open("new")
            settle()
            assertTrue(view.hasText("新歌 0"))
            assertFalse(view.hasText("新歌 299"))
            val list = view.nodes().first { SemanticsActions.ScrollToIndex in it.config }
            assertTrue(list.config[SemanticsActions.ScrollToIndex].action!!.invoke(300))
            settle()
            assertTrue(view.hasText("新歌 299"))
        } finally { view.close() }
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
            player.dailyRetry++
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
            override suspend fun likedSongs() = result.await()
        }
        val player = PlayerState(repository = repo, root = Tab.Profile)
        val view = scene(840, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun draw() = repeat(5) { time += 16_666_667L; view.render(time).close() }
        fun waiting() = view.nodes().any {
            it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate
        }
        try {
            draw()
            val toggle = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "listener-likes" }
            check(toggle.config[SemanticsActions.OnClick].action!!.invoke())
            draw()
            assertTrue(waiting())
            assertFalse(view.hasText("点歌曲的爱心，收藏到这里"))
            lists.complete(emptyList())
            draw()
            assertTrue(waiting())
            result.complete(LikedSongs(emptySet(), emptyList()))
            draw()
            assertFalse(waiting())
            assertTrue(view.hasText("点歌曲的爱心，收藏到这里"))
        } finally { view.close() }
    }

    @Test
    fun wideCollectionPlacesArtworkAcrossFromPlayback() {
        val state = PlayerState().apply { reduced = true; open("liked") }
        save("liked-wide", frame(1440, 900, settleFrames = 36, verify = {
            val art = nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == "collection-accent" }
            assertEquals(2, art.size)
            val play = nodes().first { "播放全部" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            assertTrue(art.all { it.boundsInRoot.left > play.boundsInRoot.right })
        }) { IeyApp(state, runClock = false) })
    }

    @Test
    fun listenerCardsOpenTheirFullPages() {
        val player = PlayerState(root = Tab.Profile).apply { reduced = true }
        val view = scene(840, 900, Gesture()) { IeyApp(player, runClock = false) }
        try {
            var time = 0L
            fun settle() = repeat(36) { time += 16_666_667L; view.render(time).close() }
            fun snapshot(name: String) {
                view.render(time).use { image ->
                    image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
                }
            }
            fun tag(id: String) = view.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
            fun press(id: String) {
                check(assertNotNull(tag(id)).config[SemanticsActions.OnClick].action!!.invoke())
                settle()
            }
            settle()
            for ((tag, route) in listOf("listener-likes" to "liked", "listener-recent" to "recent", "listener-stats" to "stats")) {
                press(tag)
                assertEquals(route, player.stack.last())
                snapshot("listener-$route")
                player.pop()
                settle()
            }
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
        save("compact_dark_now_playing_info", page(390, 844, p = 1f, stageAction = "音质"))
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
            page(1440, 900, p = 1f, trackIndex = 5, stageAction = "音质"),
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
    fun idlePlayerPreparationYieldsToInputAndReleasesItsSlots() = runBlocking {
        val player = PlayerState()
        val warmup = PlayerWarmup(quietMillis = 40)
        val prepared = mutableListOf<String>()
        var live = 0
        @Composable fun part(name: String) {
            DisposableEffect(Unit) {
                prepared.add(name)
                live++
                onDispose { live-- }
            }
            androidx.compose.material3.Text(name, Modifier.testTag("warm-only"))
        }
        val view = scene(320, 240, Gesture(), context = coroutineContext) {
            Box(Modifier.fillMaxSize().then(warmup.input)) {
                warmup.Prepare(player, player.expansionTarget > 0f, true,
                    controls = { part("controls") }, tools = { part("tools") }, backdrop = { part("backdrop") })
            }
        }
        var time = 0L
        suspend fun tick() {
            time += 16_666_667L
            view.render(time).close()
            yield()
            assertFalse(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "warm-only" })
        }
        try {
            tick()
            kotlinx.coroutines.delay(60)
            repeat(20) { if (prepared.isEmpty()) tick() }
            assertEquals(listOf("controls"), prepared)
            view.sendPointerEvent(PointerEventType.Move, Offset(12f, 12f))
            tick()
            assertEquals(0, live)
            assertEquals(listOf("controls"), prepared)
            kotlinx.coroutines.delay(60)
            repeat(20) { tick() }
            assertEquals(listOf("controls", "tools", "backdrop"), prepared)
            assertEquals(0, live)
            player.expansionTarget = 1f
            tick()
            player.expansionTarget = 0f
            tick()
            assertEquals(Modifier, warmup.input)
        } finally { view.close() }
    }

    @Test
    fun openingOrClosingDuringPlayerPreparationDisposesPendingWork() = runBlocking {
        for (open in listOf(true, false)) {
            val player = PlayerState()
            val warmup = PlayerWarmup(quietMillis = 0)
            var started = false
            var live = 0
            var later = false
            val view = scene(320, 240, Gesture(), context = coroutineContext) {
                warmup.Prepare(player, player.expansionTarget > 0f, true, controls = {
                    started = true
                    DisposableEffect(Unit) {
                        live++
                        onDispose { live-- }
                    }
                }, tools = { SideEffect { later = true } }, backdrop = {})
            }
            var time = 0L
            suspend fun tick() {
                time += 16_666_667L
                view.render(time).close()
                yield()
            }
            try {
                repeat(20) { if (!started) tick() }
                assertTrue(started)
                if (open) {
                    player.expansionTarget = 1f
                    repeat(8) { tick() }
                    assertEquals(Modifier, warmup.input)
                }
            } finally { view.close() }
            yield()
            assertEquals(0, live)
            assertFalse(later)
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
                        LocalMobileUi provides true,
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
        fun panel(tag: String) = scene.nodes().singleOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }?.boundsInRoot
        try {
            advance()
            val queue = assertNotNull(panel("queue-panel"))
            gesture.start()
            gesture.progress(.6f)
            advance()
            assertEquals(queue.top + .6f * queue.height, assertNotNull(panel("queue-panel")).top, 1f)
            gesture.cancel()
            advance(45)
            assertTrue(state.queue)
            assertEquals(queue, panel("queue-panel"))
            gesture.finish()
            advance()
            assertFalse(state.queue)
            assertEquals(1f, state.expansionTarget)
            advance(45)
            assertNull(panel("queue-panel"))
            assertFalse(scene.nodes().any {
                "收起舞台" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            })
            scene.tap("更多播放操作")
            advance(30)
            assertTrue(scene.hasText("播放器显示选项"))
            assertTrue(scene.hasText("调节音量"))
            scene.sendPointerEvent(PointerEventType.Press, Offset(4f, 4f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(4f, 4f))
            advance(30)
            scene.tap("歌曲评论")
            advance(45)
            assertNotNull(state.commentsTrack)
            fun commentTop() = assertNotNull(panel("comments-panel")).top
            val top = commentTop()
            gesture.start()
            gesture.progress(.5f)
            advance()
            assertTrue(commentTop() > top + 100f)
            gesture.cancel()
            advance(45)
            assertEquals(top, commentTop(), 1f)
            gesture.finish()
            advance(45)
            assertNull(state.commentsTrack)
            assertNull(panel("comments-panel"))
            assertEquals(1f, state.expansionTarget)
            scene.tap("更多播放操作")
            advance(30)
            scene.chooseItem("音质")
            advance(30)
            assertNotNull(panel("audio-info-panel"))
            scene.chooseItem("音质")
            advance(30)
            assertTrue(scene.hasText("播放器显示选项"))
            assertNull(panel("audio-info-panel"))
            scene.sendPointerEvent(PointerEventType.Press, Offset(4f, 4f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(4f, 4f))
            advance(30)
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
    fun discoveryMountsVisibleRowsAndPlaysBeyondThePreview() {
        val player = PlayerState(root = Tab.Discover)
        val view = scene(390, 700, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun settle() = repeat(36) { time += 25_000_000L; view.render(time).close() }
        fun row(index: Int) = view.nodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == "track-row-${player.newSongs[index].id}"
        }
        try {
            settle()
            assertTrue(player.newSongs.size > 8)
            assertNull(row(7))
            val list = view.nodes().first { SemanticsActions.ScrollBy in it.config &&
                SemanticsProperties.VerticalScrollAxisRange in it.config }
            assertTrue(list.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 5000f))
            settle()
            assertNull(row(8))
            val point = assertNotNull(row(7)).boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Touch)
            settle()
            assertEquals(player.newSongs[7], player.track)
            assertEquals(player.newSongs[8], player.nextInQueue.first())
        } finally { view.close() }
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
        try {
            draw()
            assertNotNull(tag("chart-loading"))
            catalog.complete(charts)
            draw()
            tab(second.id)
            assertEquals(listOf(first.id), requests)
            assertNotNull(tag("chart-loading"))
            select(second.id)
            val song = runBlocking { LocalIeyRepository.chartTracks(second.id) }.first()
            fun leadAction() = assertNotNull(tag("chart-song-${second.id}-${song.id}"))
                .subtree().firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick) }
            player.play(song, listOf(song), "daily")
            draw()
            assertEquals("播放${song.name}", leadAction().label)
            check(leadAction().action!!.invoke())
            draw()
            assertEquals("playlist/${second.id}", player.queueSource)
            assertEquals("暂停${song.name}", leadAction().label)
            check(leadAction().action!!.invoke())
            assertFalse(player.playing)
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
    fun artistGridOpensAlbumAndPlaysTheChosenTrack() {
        val tracks = runBlocking { LocalIeyRepository.dailySongs().take(3) }
        val releases = List(7) { index ->
            val title = if (index == 1) "这是一张需要换行显示完整标题的专辑" else "唱片 $index"
            CatalogEntry(index.toULong() + 100uL, title, null, publishedMs = 0L, trackCount = 3)
        }
        val repository = object : IeyRepository by LocalIeyRepository {
            override suspend fun artistTopSongs(id: ULong) = CatalogDetail(CatalogEntry(id, "测试歌手", null), tracks)
            override suspend fun artistAlbums(id: ULong, offset: Int, limit: Int) = releases.drop(offset).take(limit)
            override suspend fun albumDetail(id: ULong) = CatalogDetail(releases.single { it.id == id }, tracks)
        }
        val player = PlayerState(repository = repository).apply { reduced = true; open("artist/999") }
        val view = scene(1100, 960, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun settle(name: String) {
            repeat(20) { time += 50_000_000L; view.render(time).close() }
            view.render(time).use { image ->
                image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        }
        fun press(tag: String) {
            val node = view.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            val button = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(button.config[SemanticsActions.OnClick].action!!())
        }
        try {
            settle("detail-songs")
            press("artist-releases-tab")
            settle("detail-releases")
            assertTrue(view.hasText(releases[1].name))
            press("release-art-101")
            settle("detail-album")
            press("album-track-${tracks[1].id}")
            assertEquals(tracks[1].id, player.track?.id)
            assertEquals("album/101", player.queueSource)
            assertEquals(tracks[2], player.nextInQueue.first())
        } finally { view.close() }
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
            check(tagged("library-stats").config[SemanticsActions.OnClick].action!!.invoke())
            settle()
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
    fun filteringWaitsForTheWholePlaylistBeforeStartingAQueue() {
        val release = CompletableDeferred<Unit>()
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
                val (a, b, c) = dailySongs().take(3).map { it.copy(name = "匹配${it.id}") }
                val songs = listOf(a, b, a, c)
                if (offset > 0) release.await()
                return PlaylistDetail(PlaylistSummary(id, "分页", 4), null, 4, offset,
                    songs.drop(offset).take(2), trackIds = songs.map { it.id })
            }
        }
        val player = PlayerState(repository = repo).apply {
            reduced = true
            open("list/71")
        }
        val view = scene(1100, 900, Gesture()) { IeyApp(player, runClock = false) }
        var time = 0L
        fun settle() = repeat(12) {
            time += 20_000_000L
            view.render(time).close()
        }
        fun tag(name: String) = view.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        try {
            settle()
            val first = (player.currentVisit as PageVisit.Playlist).detail!!.tracks.first()
            val row = "track-row-${first.id}"
            assertNotNull(tag(row))
            view.tap("歌单内查找和排序")
            settle()
            assertNotNull(tag("playlist-filter")).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("匹配"))
            settle()
            assertNull(tag(row))
            release.complete(Unit)
            settle()
            assertNotNull(tag(row)).config[SemanticsActions.OnClick].action!!.invoke()
            assertEquals(4, player.upcoming.size)
            assertEquals(first.id, player.track?.id)
            val copies = view.nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == row }
            assertEquals(2, copies.count())
            copies.last().config[SemanticsActions.OnClick].action!!.invoke()
            assertEquals(player.upcoming.last(), player.nextInQueue.first())
            assertTrue(player.playing)
            settle()
            val updated = view.nodes().filter { it.config.getOrNull(SemanticsProperties.TestTag) == row }
            assertEquals(listOf(false, true), updated.map { it.config[SemanticsProperties.Selected] }.toList())
            updated.last().config[SemanticsActions.OnClick].action!!.invoke()
            assertFalse(player.playing)
        } finally { view.close() }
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
    fun floatingLyricsFollowInstrumentalBreaksAndBackwardSeeks() {
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun lyrics(id: ULong) = LyricDocument(listOf(
                LyricLine(0, null, "第一句", emptyList(), null),
                LyricLine(2000, null, "", emptyList(), null),
                LyricLine(9000, null, "第二句", emptyList(), null),
            ))
        }
        val player = PlayerState(repository = repo).apply { reduced = true }
        runBlocking {
            player.loadDaily()
            player.loadLyrics(player.track!!.id)
        }
        val view = scene(520, 178, Gesture()) {
            studio.iey.theme.IeyTheme(player.ambientPalette, true, true) { FloatingPlayerContent(player, true) {} }
        }
        var time = 0L
        fun seek(ms: Long) {
            player.syncPlayback(ms, false)
            repeat(3) { time += 16_666_667; view.render(time).close() }
        }
        try {
            seek(9000)
            assertTrue(view.hasText("第二句"))
            seek(4000)
            assertFalse(view.hasText("第一句"))
            assertTrue(view.nodes().any { "间奏" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
            seek(0)
            assertTrue(view.hasText("第一句"))
        } finally { view.close() }
    }

    @Test
    fun floatingLyricsUseTheCurrentTrackAndPlayback() {
        val player = PlayerState().apply { reduced = true }
        runBlocking {
            player.loadDaily()
            player.play(player.daily.first(), player.daily, "daily")
            player.loadLyrics(player.track!!.id)
        }
        player.syncPlayback(26000, true)
        save("floating-player", frame(520, 178, verify = {
            assertTrue(hasText("置顶"))
            tap("暂停")
            assertFalse(player.playing)
        }) {
            studio.iey.theme.IeyTheme(player.ambientPalette, true, true) {
                androidx.compose.material3.Surface { FloatingPlayerContent(player, true) {} }
            }
        })
    }

    @Test
    fun pinnedLyricsCenterTheWholeCueAfterSeekingAndChangingTranslations() = runBlocking {
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun lyrics(id: ULong) = LyricDocument(List(30) { index ->
                LyricLine(index * 3000L, 3000L, "第 $index 行，风从窗边吹过", emptyList(),
                    "The wind passes by the window and moves the curtain.", "fēng cóng chuāng biān chuī guò")
            })
        }
        val player = PlayerState(repository = repo).apply {
            reduced = true
            lyricTranslations = true
            lyricRomanization = true
        }
        player.loadDaily()
        player.loadLyrics(player.track!!.id)
        val view = scene(380, 920, Gesture()) {
            studio.iey.theme.IeyTheme(player.ambientPalette, true, true) { Lyrics(player, compact = true, pinned = true) }
        }
        var time = 0L
        fun centered(index: Int): Float {
            repeat(24) { time += 16_666_667L; view.render(time).close() }
            val cue = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "lyric-line-$index" }
            assertEquals(460f, cue.boundsInRoot.center.y, 2f)
            return cue.boundsInRoot.height
        }
        try {
            centered(0)
            player.seekMs(45000)
            val translated = centered(15)
            player.lyricTranslations = false
            player.lyricRomanization = false
            assertTrue(centered(15) < translated)
            player.seekMs(87000)
            centered(29)
            Unit
        } finally { view.close() }
    }

    @Test
    fun railWidthAndHistoryTravelTogether() {
        val state = PlayerState()
        val view = scene(1280, 820, Gesture()) { IeyApp(state, runClock = false) }
        var time = 0L
        fun step(): Float {
            time += 16_666_667L
            view.render(time).close()
            fun bounds(tag: String) = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
            val width = bounds("navigation-rail").width
            assertEquals(width, bounds("content-canvas").left, 1f)
            assertEquals(width + 4f, bounds("history-controls").left, 1f)
            return width
        }
        try {
            repeat(6) { step() }
            for (collapsed in listOf(true, false)) {
                state.compactRail = collapsed
                val widths = List(48) { step() }
                assertTrue(widths.any { it in 90f..190f })
                assertEquals(if (collapsed) 84f else 200f, widths.last(), 1f)
            }
        } finally { view.close() }
    }

    @Test
    fun railToggleStaysAtTheFootOfBothLayouts() {
        val state = PlayerState().apply { reduced = true }
        val view = scene(1280, 820, Gesture()) { IeyApp(state, runClock = false) }
        try {
            fun settle() = repeat(12) { view.render(System.nanoTime()).close() }
            fun button(label: String) = view.nodes().single {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }.boundsInRoot
            settle()
            val expanded = button("收起导航")
            view.tap("收起导航")
            settle()
            assertTrue(state.compactRail)
            assertEquals(expanded.center.y, button("展开导航").center.y, 1f)
            view.tap("展开导航")
            settle()
            assertFalse(state.compactRail)
        } finally { view.close() }
    }

    @Test
    fun trackpadKeepsItsAxisAndRowUntilTheGestureEnds() {
        val axis = studio.iey.feature.QueueWheelAxis()
        val first = Any()
        val second = Any()
        val moves = mutableListOf<Float>()
        fun scroll(t: Long, x: Float, y: Float, row: Any) = axis.route(t, x, y, row) { moves += it }
        assertFalse(scroll(0, 1f, 3f, first))
        assertFalse(scroll(15, 4f, 1f, second))
        assertTrue(scroll(250, 5f, 1f, first))
        assertTrue(scroll(264, 1f, 4f, first))
        assertTrue(scroll(280, 4f, 1f, second))
        assertEquals(listOf(5f, 1f), moves)
        assertFalse(scroll(500, 1f, 2f, second))
    }

    @Test
    fun pinnedWorkspaceKeepsNavigationAndSwitchesToLyrics() = runBlocking {
        val player = PlayerState().apply { reduced = true }
        player.loadDaily()
        player.play(player.daily.first(), player.daily, "daily")
        player.queue = true
        val surface = scene(1440, 900, Gesture(), context = coroutineContext.minusKey(kotlinx.coroutines.Job)) { IeyApp(player, runClock = false) }
        try {
            suspend fun settle() = repeat(12) { surface.render(System.nanoTime()).close(); kotlinx.coroutines.delay(12) }
            settle()
            fun canvasWidth() = surface.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "listening-main" }.boundsInRoot.width
            val floatingWidth = canvasWidth()
            surface.tap("固定")
            settle()
            fun bounds(tag: String) = surface.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
            fun aligned() {
                val sidebar = bounds("listening-sidebar")
                val canvas = bounds("content-canvas")
                assertEquals(canvas.top, sidebar.top, 1f)
                assertEquals(canvas.bottom, sidebar.bottom, 1f)
            }
            aligned()
            assertTrue(canvasWidth() < floatingWidth)
            assertFalse(surface.hasText("接下来　${player.pendingRows.size} 首"))
            assertTrue(surface.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "navigation-rail" })
            surface.render(System.nanoTime()).use { image ->
                image.encodeToData()!!.use { save("pinned-queue", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            surface.chooseItem("歌词")
            settle()
            aligned()
            surface.render(System.nanoTime()).use { image ->
                image.encodeToData()!!.use { save("pinned-lyrics", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            assertTrue(surface.nodes().any { "取消固定" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
            val lyrics = surface.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "lyric-stack" }
            assertTrue(lyrics.boundsInRoot.height > 700f)
            val active = surface.nodes().single {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("lyric-line-") == true &&
                    it.config.getOrNull(SemanticsProperties.Selected) == true
            }
            assertEquals(lyrics.boundsInRoot.center.y, active.boundsInRoot.center.y, 2f)
            surface.tap("关闭侧栏")
            settle()
            assertFalse(player.queue)
            assertEquals(floatingWidth, canvasWidth())
            player.queue = true
            settle()
            assertEquals(floatingWidth, canvasWidth())
            assertFalse(surface.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "listening-sidebar" })
            surface.render(System.nanoTime()).use { image ->
                image.encodeToData()!!.use { save("floating-queue", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        } finally { surface.close() }
    }

    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    @Test
    fun savedPlaylistSearchKeepsAMatchUsableAboveLandscapeKeyboard() {
        val player = PlayerState().apply { reduced = true }
        runBlocking { player.libraryRequests.getValue(Feed.Lists)() }
        val height = mutableStateOf(320)
        val visible = mutableStateOf(true)
        val view = scene(844, 320, Gesture()) {
            MaterialTheme {
                androidx.compose.animation.SharedTransitionLayout(Modifier.height(height.value.dp).background(MaterialTheme.colorScheme.surface)) {
                    androidx.compose.animation.AnimatedContent(Unit) { _ ->
                        CompositionLocalProvider(LocalMobileUi provides true,
                            androidx.navigation3.ui.LocalNavAnimatedContentScope provides this) {
                            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                            if (visible.value) holder.SaveableStateProvider("lists") {
                                SavedPlaylistsPage(player, IeyDensityTokens.at(844.dp), 0.dp)
                            }
                        }
                    }
                }
            }
        }
        var time = 0L
        fun settle(name: String) {
            repeat(18) { time += 33_333_333L; view.render(time).close() }
            view.render(time).use { image ->
                image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        }
        fun node(tag: String) = view.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        try {
            settle("saved-wide")
            val first = player.libraryPlaylists.first()
            view.tap("查找我的歌单")
            height.value = 164
            settle("saved-keyboard")
            val field = assertNotNull(node("playlist-filter"))
            assertTrue(field.config[SemanticsProperties.Focused])
            assertTrue(field.config[SemanticsActions.SetText].action!!(AnnotatedString(first.name)))
            settle("saved-match")
            val bounds = assertNotNull(node("playlist-filter")).boundsInRoot
            val match = assertNotNull(node("saved-playlist-${first.id}"))
            assertTrue(match.boundsInRoot.height >= 48f && match.boundsInRoot.top >= bounds.bottom,
                "Field $bounds, result ${match.boundsInRoot}")
            assertTrue(view.hasText(first.name))
            val selection = node("playlist-filter")!!.config[SemanticsActions.SetSelection].action!!
            assertTrue(selection(1, 2, false))
            settle("saved-selected")
            visible.value = false
            settle("saved-away")
            visible.value = true
            settle("saved-return")
            val restored = node("playlist-filter")!!.config
            assertEquals(first.name, restored[SemanticsProperties.EditableText].text)
            assertEquals(androidx.compose.ui.text.TextRange(1, 2), restored[SemanticsProperties.TextSelectionRange])
            view.tap("清除搜索词")
            settle("saved-cleared")
            assertEquals("", node("playlist-filter")!!.config[SemanticsProperties.EditableText].text)
            view.tap("结束查找")
            settle("saved-short")
            assertTrue(assertNotNull(node("saved-playlist-${first.id}")).boundsInRoot.height >= 48f)
            height.value = 320
            settle("saved-restored")
            assertNull(node("playlist-filter"))
            assertNotNull(node("playlist-kind-all"))
        } finally { view.close() }
    }

    @Test
    fun phoneQueueFitsShortListsAndKeepsSearchHeightStable() {
        val songs = runBlocking { LocalIeyRepository.dailySongs() }
        val player = PlayerState().apply {
            reduced = true
            play(songs.first(), songs.take(3), "daily")
            queue = true
        }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(player, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(25) { time += 33_333_333L; view.render(time).close() }
        fun bounds(tag: String) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }.boundsInRoot
        try {
            settle()
            val short = bounds("queue-panel")
            val last = bounds("queued-${songs[2].id}")
            assertEquals(844f, short.bottom, 1f)
            assertTrue(last.height >= 48f && short.bottom - last.bottom in 0f..24f)

            val start = Offset(last.right - 24f, last.center.y)
            view.sendPointerEvent(PointerEventType.Press, start, type = PointerType.Touch)
            repeat(10) { step ->
                view.sendPointerEvent(PointerEventType.Move, start - Offset((step + 1) * 26f, 0f), type = PointerType.Touch)
                time += 16_666_667L
                view.render(time).close()
            }
            view.sendPointerEvent(PointerEventType.Release, start - Offset(260f, 0f), type = PointerType.Touch)
            settle()
            assertEquals(listOf(songs[1]), player.nextInQueue)
            val undo = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "撤销" }
            }.boundsInRoot
            assertTrue(undo.bottom <= bounds("queue-panel").top)
            view.sendPointerEvent(PointerEventType.Press, undo.center, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, undo.center, type = PointerType.Touch)
            settle()
            assertEquals(songs.subList(1, 3), player.nextInQueue)
            assertEquals(last, bounds("queued-${songs[2].id}"))

            view.tap("查找待播歌曲")
            settle()
            val expanded = bounds("queue-panel")
            assertTrue(expanded.height > short.height)
            val input = view.nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null &&
                it.config.getOrNull(SemanticsProperties.Focused) == true }
            assertTrue(input.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("no such track")))
            settle()
            assertTrue(view.hasText("没有匹配的曲目"))
            assertEquals(expanded, bounds("queue-panel"))
            view.tap("退出查找")
            settle()
            assertEquals(short, bounds("queue-panel"))
            player.play(songs.first(), songs, "daily")
            settle()
            assertEquals(expanded.height, bounds("queue-panel").height, 1f)
            player.clearUpcoming()
            settle()
            assertTrue(view.hasText("没有待播歌曲"))
            assertTrue(bounds("queue-panel").height < short.height)
        } finally { view.close() }
    }

    @Test
    fun landscapeQueueLeavesRoomForSongsWhenTheKeyboardOpens() {
        val player = PlayerState().apply { reduced = true }
        runBlocking { player.loadDaily() }
        player.play(player.daily.first(), player.daily, "daily")
        player.queue = true
        val height = mutableStateOf(320)
        val view = scene(844, 320, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) {
                Box(Modifier.height(height.value.dp)) { IeyApp(player, runClock = false) }
            }
        }
        var time = 0L
        fun settle(name: String) {
            repeat(18) { time += 33_333_333L; view.render(time).close() }
            view.render(time).use { image ->
                image.encodeToData()!!.use { save(name, ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
        }
        fun node(tag: String) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }
        fun bounds(tag: String) = node(tag).boundsInRoot
        try {
            settle("landscape-queue")
            val initial = bounds("queue-list").height
            view.tap("查找待播歌曲")
            height.value = 164
            settle("landscape-queue-keyboard")
            val remaining = bounds("queue-list").height
            assertTrue(initial >= 160f && remaining >= 72f, "Queue heights before and during search: $initial, $remaining")
            assertTrue(bounds("queued-${player.nextInQueue.first().id}").height >= 48f)
            val target = player.nextInQueue.last()
            val input = view.nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null &&
                it.config.getOrNull(SemanticsProperties.Focused) == true }
            assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString(target.name)))
            settle("landscape-queue-match")
            assertTrue(bounds("queued-${target.id}").height >= 48f)
            assertTrue(node("queued-${target.id}").config[SemanticsActions.OnClick].action!!())
            height.value = 320
            settle("landscape-queue-restored")
            assertEquals(target.id, player.track?.id)
            assertTrue(bounds("queued-${player.nextInQueue.first().id}").height >= 48f)
            assertEquals(initial, bounds("queue-list").height, 1f)
        } finally { view.close() }
    }

    @Test
    fun phoneQueueDragsAndPlaysTheSecondCopy() {
        val (a, b, c) = runBlocking { LocalIeyRepository.dailySongs() }
        val player = PlayerState().apply {
            reduced = true
            play(c, listOf(c, a, b, a))
        }
        val view = scene(390, 800, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) {
                MaterialTheme { QueuePanel(player, true, Modifier.fillMaxSize()) }
            }
        }
        var time = 0L
        fun settle() = repeat(6) { time += 100_000_000L; view.render(time).close() }
        fun tapLabel(label: String) {
            val at = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
            }.boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
        }
        fun copies(prefix: String) = view.nodes().filter {
            it.config.getOrNull(SemanticsProperties.TestTag) == "$prefix-${a.id}"
        }.sortedBy { it.boundsInRoot.top }
        try {
            settle()
            val firstTop = copies("queued").first().boundsInRoot.top
            view.tap("编辑待播队列")
            settle()
            assertTrue(view.nodes().any { "清空待播" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
            assertEquals(firstTop, copies("queued").first().boundsInRoot.top, 1f)
            view.render(time).use { image ->
                image.encodeToData()!!.use { save("phone-queue-duplicates", ImageIO.read(ByteArrayInputStream(it.bytes))) }
            }
            val handles = copies("queue-handle")
            assertEquals(2, handles.size)
            val second = player.pendingRows.last()
            val from = handles.last().boundsInRoot.center
            val to = handles.first().boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, from, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Move, to, type = PointerType.Touch)
            assertTrue(player.draggingQueue)
            view.sendPointerEvent(PointerEventType.Release, to, type = PointerType.Touch)
            settle()
            assertFalse(player.draggingQueue)
            assertSame(second, player.pendingRows.first())
            tapLabel("完成")
            settle()
            assertTrue(copies("queued").last().config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(a, player.track)
            assertEquals(b, player.nextInQueue.first())
        } finally { view.close() }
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
            val edit = assertNotNull(surface.nodes().firstOrNull { "编辑待播队列" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }, "待播队列未显示编辑入口")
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
        val palette = AmbientPalette(Color.White, Color.Black)
        val image = frame(120, 200) {
            Canvas(Modifier.fillMaxSize().progressiveBottomBlur(palette)) { drawRect(Color.White) }
        }
        val samples = (0 until 200).map { image.getRGB(60, it) and 255 }
        assertEquals(255, samples.first())
        assertTrue(samples.last() < 90)
        assertTrue(samples.zipWithNext().all { (a, b) -> a - b in -1..4 })
    }

    @Test
    fun artistHeaderPreservesWhiteAndFadesGraduallyAlongBothAxes() {
        val image = frame(720, 300) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                FeatheredHeaderCover(300.dp, Color.Black, Color.Black) { modifier ->
                    Canvas(modifier) { drawRect(Color.White) }
                }
            }
        }
        fun brightness(x: Int, y: Int) = image.getRGB(x, y) and 255
        assertEquals(255, brightness(600, 50))
        for (ramp in listOf((500 downTo 300).map { brightness(it, 50) },
            (100 until 300).map { brightness(600, it) })) {
            assertTrue(ramp.first() >= 250 && ramp.last() <= 2)
            assertTrue(ramp.count { it in 5..250 } > 100)
            assertTrue(ramp.zipWithNext().all { (a, b) -> a - b in -1..5 })
        }
        assertTrue(abs(brightness(600, 210) - brightness(710, 210)) <= 1)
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
    fun desktopFlowReturnsAfterCollapseAndNeverShowsThroughThePlayer() {
        val state = PlayerState(repository = object : IeyRepository by LocalIeyRepository {}).apply {
            reduced = true
            style = BackgroundStyle.FullAmbientFlow
        }
        runBlocking { state.loadDaily() }
        val view = scene(960, 640, Gesture()) { IeyApp(state, runClock = false, playbackHosted = true) }
        var time = 0L
        fun edge(): List<Int> {
            repeat(12) { time += 100_000_000L; view.render(time).close() }
            return view.render(time).use { image ->
                image.encodeToData()!!.use { data ->
                    val pixels = ImageIO.read(ByteArrayInputStream(data.bytes))
                    (20 until 640 step 60).map { pixels.getRGB(2, it) }
                }
            }
        }
        try {
            val workspace = edge()
            assertTrue(workspace.distinct().size > 2)
            state.expansionTarget = 1f
            val stage = edge()
            state.style = BackgroundStyle.PlayerStageOnly
            assertEquals(stage, edge())
            state.expansionTarget = 0f
            assertEquals(1, edge().distinct().size)
            state.style = BackgroundStyle.FullAmbientFlow
            assertEquals(workspace, edge())
            state.expansionTarget = 1f
            edge()
            state.expansionTarget = 0f
            assertEquals(workspace, edge())
        } finally { view.close() }
    }

    @Test
    fun ambientContrastForEverySleeve() {
        for (song in runBlocking { LocalIeyRepository.dailySongs() }) {
            val sampled = java.util.concurrent.atomic.AtomicReference<AmbientPalette?>()
            val preview = scene(32, 32, Gesture()) {
                Artwork(song.sleeve, Modifier.fillMaxSize(), onPalette = sampled::set)
            }
            try {
                // Palette extraction runs off the render thread. Advance frames until it returns.
                val deadline = System.nanoTime() + 5_000_000_000L
                while (sampled.get() == null && System.nanoTime() < deadline) {
                    preview.render(System.nanoTime()).close()
                    if (sampled.get() == null) Thread.sleep(5)
                }
                verifyAmbientContrast(song.name, checkNotNull(sampled.get()) { "封面取色超时 ${song.name}" })
            } finally {
                preview.close()
            }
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
            assertEquals(.6f, fraction, "拖动预览期间不反复请求音频跳转")
            scene.sendPointerEvent(PointerEventType.Release, Offset(220f, 24f))
            advance(40)
            assertEquals((220f - 7f) / 286f, fraction, .01f)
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

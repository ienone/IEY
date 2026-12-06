@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.navigationevent.*
import androidx.navigationevent.compose.*
import kotlin.coroutines.CoroutineContext
import kotlin.test.*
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

class AppFlowTest {
    private class Rooms(private val songs: List<TrackSummary>) : TogetherRepository {
        var members = mutableSetOf<ULong>()
        var order = emptyList<ULong>()
        var command: RoomPlayback? = null
        var reports = 0
        override suspend fun room(owner: ULong) = if (owner in members) ListeningRoom("shared", members.map { "听众$it" }) else null
        override suspend fun createRoom(owner: ULong): ListeningRoom { members.add(owner); return checkNotNull(room(owner)) }
        override suspend fun joinRoom(owner: ULong, room: String, inviter: ULong) = createRoom(owner)
        override suspend fun leaveRoom(owner: ULong, room: String) { members.remove(owner) }
        override suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>) =
            RoomSnapshot(command, this.order.takeUnless { it == order }.orEmpty())
        override suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong) { this.order = order }
        override suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long) {}
        override suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong) {
            reports++
            val clock = kotlin.time.Clock.System.now().toEpochMilliseconds().toULong()
            this.command = RoomPlayback(command.song, owner, command.playing, command.position,
                maxOf(clock, (this.command?.sequence ?: 0u) + 1u))
        }
        override suspend fun roomTracks(owner: ULong, ids: List<ULong>) = ids.map { id -> songs.first { it.id == id } }
    }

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
                    LocalRemoteArtwork provides false,
                    LocalDemoArtwork provides true,
                    LocalNavigationEventDispatcherOwner provides owner,
                ) {
                    content()
                }
            },
        )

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

    @Test
    fun mobileSwipesNavigateLyricsAndQueueWithoutSkipping() {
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
                fun swipe(dx: Float) {
                    touch(PointerEventType.Press, origin.center)
                    for (step in 1..8) touch(PointerEventType.Move, origin.center + Offset(dx * step / 8, 0f))
                    touch(PointerEventType.Release, origin.center + Offset(dx, 0f))
                    repeat(45) { frame() }
                    assertEquals(before, state.track?.id)
                }
                swipe(-24f)
                assertFalse(state.lyrics)
                swipe(-140f)
                assertTrue(state.lyrics)
                assertFalse(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "stage-artist" })
                swipe(140f)
                assertFalse(state.lyrics)
                assertFalse(state.queue)
                swipe(140f)
                assertTrue(state.queue)
                state.queue = false
                repeat(45) { frame() }
            }
        } finally { view.close() }
    }

    @Test
    fun phoneSongShortcutsDoNotStartPlayback() = runBlocking {
        val songs = LocalIeyRepository.dailySongs().take(3).mapIndexed { i, song ->
            when (i) {
                1 -> song.copy(name = "很长的歌名也要保留独立操作区域（现场版）")
                2 -> song.copy(id = DeviceIdBase + 1u)
                else -> song
            }
        }
        var loads = 0
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun searchTracks(keywords: String, offset: Int, limit: Int) = songs
            override suspend fun songHearts(id: ULong): Long { loads++; return 12345 }
            override suspend fun songCommentCount(id: ULong) = 719L
        }
        val state = PlayerState(repository = repo).apply {
            reduced = true
            play(songs.first(), songs)
            openSearch()
            query = "歌"
            search.songs.loadMore()
            loadHearts(songs[1].id)
            loadHearts(songs[1].id)
        }
        assertEquals(1, loads)
        val view = scene(320, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true,
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, 1.4f)) {
                IeyApp(state, runClock = false)
            }
        }
        var time = 0L
        fun settle() = repeat(12) { time += 50_000_000L; view.render(time).close() }
        try {
            settle()
            fun actionBounds(label: String) = view.nodes().single {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }.boundsInRoot
            val heart = actionBounds("喜欢《${songs[1].name}》")
            val more = actionBounds("${songs[1].name}的更多操作")
            val count = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "1.2万" } &&
                    node.boundsInRoot.center.y in heart.top..heart.bottom
            }.boundsInRoot
            assertEquals(more.center.y, heart.center.y, 1f)
            assertTrue(count.center.y < heart.center.y && count.center.x > heart.center.x)
            assertTrue(count.right <= heart.right && count.top >= heart.top)
            view.tap("喜欢《${songs[1].name}》")
            settle()
            assertTrue(state.isLiked(songs[1].id))
            assertEquals(12345L, state.loadHearts(songs[1].id))
            assertTrue(loads >= 2)
            view.tap("取消喜欢《${songs[1].name}》")
            settle()
            assertFalse(state.isLiked(songs[1].id))
            view.tap("下一首播放《${songs[2].name}》")
            settle()
            assertEquals(songs[0].id, state.track?.id)
            assertEquals(songs[2].id, state.upcoming[1].id)
            view.tap("${songs[1].name}的更多操作")
            settle()
            // The sheet opens in a separate composition.
            repeat(30) {
                if (!view.hasText("下一首播放")) {
                    yield()
                    time += 16_666_667L
                    view.render(time).close()
                }
            }
            assertTrue(view.hasText("下一首播放"))
            fun textBounds(value: String) = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
            }.boundsInRoot
            val hearts = textBounds("12,345")
            val comments = textBounds("719")
            assertTrue(hearts.left > textBounds("喜欢这首歌").right)
            assertTrue(comments.left > textBounds("歌曲评论").right)
            assertEquals(hearts.right, comments.right, 2f)
        } finally { view.close() }
    }

    private fun ImageComposeScene.hasText(value: String) =
        nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }
        }

    @Test
    fun playlistStartsItsOwnQueueThenResumesAndShuffles() = runBlocking {
        val daily = runBlocking { LocalIeyRepository.dailySongs() }
        val current = daily.first()
        val first = daily[1]
        val tracks = listOf(first) + List(49) { first.copy(id = (12000 + it).toULong()) } + current
        val offsets = mutableListOf<Int>()
        val repo =
            object : IeyRepository by LocalIeyRepository {
                override suspend fun streamInfo(id: ULong, quality: Quality) =
                    LocalIeyRepository.streamInfo(first.id, quality).copy(songId = id)

                override suspend fun lyrics(id: ULong) = LyricDocument(emptyList())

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
            assertEquals(listOf(0), offsets, "打开歌单只需第一页")
            // A matching song in a different queue must not turn this playlist into a pause button.
            scene.tap("播放歌单")
            advance()
            assertEquals(0f, state.expansionTarget)
            state.seek(94)
            scene.tap("暂停歌单")
            advance()
            assertFalse(state.playing)
            scene.tap("播放歌单")
            advance()
            assertEquals(94, state.seconds)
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
            click(tag("insert-emoticon-大笑"))
            view.chooseItem("发布")
            settle()
            assertNull(tag("comment-editor"))
            assertEquals(listOf<Pair<ULong?, String>>(12uL to "给小舟", 11uL to "给主楼", null to "新[大笑]评论"), sent)
        } finally { view.close() }
    }

    @Test
    fun mobileRoomCanCloseAndLeaveWhileSongCountsRemainVisible() {
        val songs = runBlocking { LocalIeyRepository.dailySongs().take(2) }
        val rooms = Rooms(songs)
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun songHearts(id: ULong) = 12345L
            override suspend fun songCommentCount(id: ULong) = 321L
            var first = true
            override suspend fun room(owner: ULong): ListeningRoom? {
                if (first) { first = false; return rooms.room(owner) }
                // A redundant status lookup would disable the leave button indefinitely.
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val state = PlayerState(repository = repo, expanded = 1f).apply {
            reduced = true
            runBlocking { libraryRequests.values.forEach { load -> launch { load() } } }
            play(songs.first(), songs)
        }
        val session = checkNotNull(state.together)
        // Discover the room on first open, then simulate a stalled status endpoint.
        runBlocking { rooms.createRoom(8u) }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(12) { time += 33_333_333L; view.render(time).close() }
        try {
            settle()
            assertTrue(view.hasText("1.2万"))
            assertTrue(view.hasText("321"))
            session.open()
            settle()
            assertNotNull(session.room)
            val close = view.nodes().single {
                "收起一起听" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            val title = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "一起听" }
            }
            assertTrue(close.boundsInRoot.left >= title.boundsInRoot.right)
            assertEquals(title.boundsInRoot.center.y, close.boundsInRoot.center.y, 2f)
            assertTrue(close.config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertFalse(session.visible)
            assertNotNull(session.room)
            session.open()
            settle()
            assertFalse(session.busy)
            view.chooseItem("退出房间")
            settle()
            assertNull(session.room)
        } finally { view.close() }
    }

    @Test
    fun desktopArtistWheelRestoresHeaderAfterScrollingSongs() {
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun artistTopSongs(id: ULong): CatalogDetail {
                val detail = LocalIeyRepository.artistTopSongs(id)
                return detail.copy(tracks = List(40) {
                    detail.tracks.first().copy(id = (8000 + it).toULong())
                })
            }
        }
        val state = PlayerState(repository = repo).apply { open("artist/1") }
        val browser = (state.currentVisit as PageVisit.Artist).browser
        val header = browser.header
        val list = browser.lists.getValue(browser.pager.currentValue)
        val view = scene(1440, 820, Gesture()) { IeyApp(state, runClock = false) }
        var time = 0L
        fun settle() = repeat(30) { time += 20_000_000L; view.render(time).close() }
        fun bounds(tag: String) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }.boundsInRoot
        fun wheel(point: Offset, units: Float) {
            repeat(8) {
                view.sendPointerEvent(PointerEventType.Scroll, point, scrollDelta = Offset(0f, units),
                    type = PointerType.Mouse, timeMillis = time / 1_000_000L)
                settle()
            }
        }
        try {
            settle()
            val body = bounds("artist-wide-scroll")
            wheel(body.center, 4f)
            assertTrue(list.canScrollBackward)
            assertEquals(header.heightOffsetLimit, header.heightOffset, 1f, "collapse")
            wheel(body.center, -8f)
            assertEquals(0f, header.heightOffset, 1f, "restore from list")
            wheel(bounds("artist-header").center, 4f)
            assertEquals(header.heightOffsetLimit, header.heightOffset, 1f, "collapse from header")
            val pinned = bounds("artist-pinned-bar")
            val tokens = IeyDensityTokens.at(1440.dp)
            assertEquals(tokens.maxContent.value - 2 * tokens.gutter.value, pinned.width, 1f)
            wheel(pinned.center, -8f)
            assertEquals(0f, header.heightOffset, 1f, "restore from toolbar")
        } finally { view.close() }
    }

    @Test
    fun artistSwipeLoadsAllSongsAndReturnsToPopular() {
        val tracks = runBlocking { LocalIeyRepository.dailySongs() }
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun artistTopSongs(id: ULong) = LocalIeyRepository.artistTopSongs(id).copy(biography = "歌手简介")
            override suspend fun artistSongs(id: ULong, offset: Int, limit: Int) = tracks.drop(offset).take(limit)
        }
        val state = PlayerState(repository = repo).apply { open("artist/1") }
        val browser = (state.currentVisit as PageVisit.Artist).browser
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun advance(n: Int) = repeat(n) { time += 16_666_667L; view.render(time).close() }
        fun swipe(from: Float, to: Float, y: Float = 470f) {
            fun touch(type: PointerEventType, x: Float) {
                view.sendPointerEvent(type, Offset(x, y), timeMillis = time / 1_000_000L, type = PointerType.Touch)
                advance(1)
            }
            touch(PointerEventType.Press, from)
            repeat(12) { touch(PointerEventType.Move, from + (to - from) * (it + 1) / 12f) }
            touch(PointerEventType.Release, to)
            advance(50)
        }
        try {
            advance(60)
            assertEquals(0, browser.pager.currentValue.ordinal)
            fun selectTab(tag: String, expected: Int) {
                fun bounds(name: String) = view.nodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == name
                }.boundsInRoot
                val point = bounds(tag).center
                val stationary = listOf("catalog-portrait", "artist-bio", "artist-actions", "artist-songs-tab", "artist-all-tab", "artist-releases-tab")
                val before = stationary.map(::bounds)
                view.sendPointerEvent(PointerEventType.Press, point, timeMillis = time / 1_000_000L, type = PointerType.Touch)
                advance(3)
                view.sendPointerEvent(PointerEventType.Release, point, timeMillis = time / 1_000_000L, type = PointerType.Touch)
                advance(5)
                assertEquals(2, view.nodes().count {
                    it.config.getOrNull(SemanticsProperties.TestTag) == "artist-scroll" && it.boundsInRoot.width > 0f
                }, "过渡中两侧列表应同时可见")
                assertEquals(before, stationary.map(::bounds), "切换时头像、操作区和标签应留在原位")
                advance(40)
                assertEquals(expected, browser.pager.settledValue.ordinal, tag)
                val selected = ArtistSection.entries[expected].tag
                val tab = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == selected }
                assertTrue(tab.config[SemanticsProperties.Selected] && tab.boundsInRoot.width > 0f, tag)
            }
            // Drag on the portrait itself, then switch while the header is partly collapsed.
            fun vertical(type: PointerEventType, y: Float) {
                view.sendPointerEvent(type, Offset(180f, y), timeMillis = time / 1_000_000L, type = PointerType.Touch)
                advance(2)
            }
            vertical(PointerEventType.Press, 205f)
            repeat(10) { vertical(PointerEventType.Move, 197f - it * 8f) }
            advance(12)
            vertical(PointerEventType.Release, 125f)
            advance(30)
            assertTrue(browser.header.heightOffset < -20f)
            selectTab("artist-releases-tab", 2)
            selectTab("artist-songs-tab", 0)
            val stripY = view.nodes().single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "artist-all-tab"
            }.boundsInRoot.center.y
            swipe(275f, 25f, stripY)
            assertEquals(1, browser.pager.currentValue.ordinal)
            assertEquals(tracks, browser.songs.items)
            val list = browser.lists.getValue(ArtistSection.All)
            list.requestScrollToItem(4)
            advance(6)
            val previous = list.firstVisibleItemIndex
            assertTrue(previous > 0)
            swipe(335f, 45f)
            assertEquals(2, browser.pager.currentValue.ordinal)
            swipe(45f, 335f)
            assertEquals(previous, list.firstVisibleItemIndex)
            swipe(45f, 335f)
            assertEquals(0, browser.pager.currentValue.ordinal)
        } finally { view.close() }
    }

    @Test
    fun clearingSearchHistoryRequiresConfirmation() {
        val state = PlayerState(root = Tab.Profile).apply { reduced = true; query = "林"; rememberSearch() }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(16) { time += 50_000_000L; view.render(time).close() }
        fun press(text: String) {
            val label = view.nodes().last { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
            }
            generateSequence(label) { it.parent }.first { SemanticsActions.OnClick in it.config }
                .config[SemanticsActions.OnClick].action!!.invoke()
            settle()
        }
        try {
            settle()
            val settings = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "profile-settings-button" }
            assertTrue(settings.config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertEquals("settings", state.stack.last())
            press("历史记录")
            assertEquals("settings/search", state.stack.last())
            press("清空")
            press("取消")
            assertEquals(listOf("林"), state.searchHistory.terms)
            press("清空")
            press("清空")
            assertTrue(state.searchHistory.terms.isEmpty())
        } finally { view.close() }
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
        fun settle() {
            repeat(20) { time += 50_000_000L; view.render(time).close() }
        }
        fun press(tag: String) {
            val node = view.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            val button = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(button.config[SemanticsActions.OnClick].action!!())
        }
        try {
            settle()
            press("artist-releases-tab")
            settle()
            assertTrue(view.hasText(releases[1].name))
            press("release-art-101")
            settle()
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
            waitForText("旅行")
            press("旅行")
            assertEquals("playlists", state.stack.last())
            assertTrue(scene.hasText("全部歌单"))
            state.pop()
            settle()
            press("新歌榜")
            assertEquals(Tab.Discover.name, state.stack.last())
            fun tagged(id: String) = scene.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == id }
            scene.sendPointerEvent(PointerEventType.Move, tagged("chart-tab-3779629").boundsInRoot.center, type = PointerType.Mouse)
            settle()
            check(tagged("chart-open-3779629").config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertEquals("list/3779629", state.stack.last())
            press("我的")
            assertTrue(scene.hasText("我的歌单"))
            press("我的歌单", within = "listener-page")
            assertEquals("userplaylists", state.stack.last())
            assertTrue(scene.hasText(state.userLists.first().name))
            state.pop()
            settle()
            check(tagged("profile-settings-button").config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertTrue(scene.hasText("界面与动效"))
            tagged("profile-account")
            press("歌词显示", within = "settings-list")
            assertTrue(scene.hasText("歌词预览"))
            assertEquals("settings", state.stack.last())
            state.pop()
            settle()
            assertEquals(Tab.Profile.name, state.stack.last())
            check(tagged("listener-stats").config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertEquals("stats", state.stack.last())
            waitForText("歌曲播放排行")
            press("首页")
            for ((title, route) in
                listOf("今日推荐" to "daily", "最近播放" to "recent", "推荐歌单" to "playlists")) {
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
                if (route == "playlists") {
                    assertTrue(scene.hasText("歌单广场"))
                    press("热门")
                    press("精品")
                    press("推荐")
                    waitForText("午夜放映室")
                    press("午夜放映室")
                    assertEquals("list/9008", state.stack.last())
                    state.pop()
                    settle()
                }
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
            assertFalse(scene.hasText("午夜放映室"))
            enterSearch("午夜")
            waitForText("午夜放映室")
            scene.tap("展开前三首曲目")
            settle()
            press("综合", within = "route-Search")
            waitForText("午夜放映室")
            scene.tap("收起曲目")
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
            player.pop()
            settle()
            player.returnToOrigin(player.playbackOrigin()!!.second, first.id)
            settle()
            assertEquals("匹配", assertNotNull(tag("playlist-filter")).config[SemanticsProperties.EditableText].text)
            assertNull(player.currentVisit.locate)
        } finally { view.close() }
    }

    @Test
    fun libraryShelfScrollsPastFirstPairAndMatchesSavedGrid() {
        val state = PlayerState(root = Tab.Profile).apply {
            reduced = true
            runBlocking { libraryRequests.getValue(Feed.Lists)() }
        }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun advance(count: Int = 36) = repeat(count) { time += 20_000_000L; view.render(time).close() }
        fun node(tag: String) = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun checkTile(id: ULong) {
            val art = node("playlist-art-$id").boundsInRoot
            val title = node("playlist-title-$id").boundsInRoot
            assertEquals(art.width, art.height, 1f)
            assertTrue(title.top >= art.bottom && title.height > 0f)
        }
        try {
            advance()
            val first = state.orderedPlaylists.first().id
            val last = state.orderedPlaylists.last().id
            checkTile(first)
            val shelf = node("library-playlists").boundsInRoot
            fun touch(type: PointerEventType, x: Float) {
                view.sendPointerEvent(type, Offset(x, shelf.center.y), timeMillis = time / 1_000_000L, type = PointerType.Touch)
                advance(1)
            }
            repeat(4) {
                touch(PointerEventType.Press, 340f)
                repeat(12) { touch(PointerEventType.Move, 340f - (it + 1) * 24f) }
                touch(PointerEventType.Release, 52f)
                advance()
            }
            checkTile(last)
            assertTrue(node("library-list-$last").config[SemanticsActions.OnClick].action!!())
            advance()
            assertEquals("list/$last", state.stack.last())
            state.goBack()
            advance()
            checkTile(last)
            state.open("userplaylists")
            advance()
            checkTile(first)
        } finally { view.close() }
    }

    @Test
    fun desktopShelvesNavigateWithKeyboardAndKeepVisibleBoundsOnReturn() {
        for (home in listOf(true, false)) {
            val player = PlayerState(root = if (home) Tab.Home else Tab.Profile)
            val view = scene(1280, 960, Gesture()) { IeyApp(player, runClock = false) }
            var time = 0L
            fun frame() { time += 32_000_000L; view.render(time).close() }
            fun settle() = repeat(36) { frame() }
            fun key(key: Key) {
                view.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                view.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                settle()
            }
            fun card(index: Int): SemanticsNode = view.nodes().first {
                if (home) it.config.getOrNull(SemanticsProperties.TestTag) == "daily-card-$index"
                else it.config.getOrNull(SemanticsProperties.TestTag) == "library-list-${player.orderedPlaylists[index].id}" &&
                    it.config.contains(SemanticsActions.RequestFocus)
            }
            AutoCloseable { view.close() }.use {
                settle()
                check(card(0).config[SemanticsActions.RequestFocus].action!!.invoke())
                settle()
                key(Key.DirectionRight)
                assertTrue(card(1).config[SemanticsProperties.Focused])
                key(Key.Enter)
                if (home) {
                    assertEquals(player.daily[1].id, player.track?.id)
                } else {
                    assertEquals("list/${player.orderedPlaylists[1].id}", player.stack.last())
                    player.goBack()
                    repeat(36) {
                        frame()
                        val covers = view.nodes().filter {
                            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("playlist-art-") == true
                        }.map { it.boundsInRoot }.filter { it.width > 2f }.sortedBy { it.left }
                        assertTrue(covers.zipWithNext().all { (a, b) -> a.right <= b.left + 1f }, "Overlapping sleeves $covers")
                    }
                    assertTrue(card(1).boundsInRoot.width > 100f)
                }
            }
        }
    }

    @Test
    fun phoneQueueDragsAndPlaysTheSecondCopy() {
        val (a, b, c) = runBlocking { LocalIeyRepository.dailySongs() }
        val player = PlayerState().apply {
            reduced = true
            play(c, listOf(c, a, b, a))
            queue = true
        }
        val view = scene(390, 800, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) {
                IeyApp(player, runClock = false)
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
}

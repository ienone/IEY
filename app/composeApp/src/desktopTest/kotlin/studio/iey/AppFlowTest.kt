@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package studio.iey

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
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
import kotlinx.serialization.json.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
    private val emptyCompanion = object : CompanionRepository {
        override suspend fun messages(owner: ULong, section: String, peer: ULong, cursor: Long, message: String) = InboxPage()
        override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject) = buildJsonObject {}
        override suspend fun songContext(id: ULong, section: String) = SongInfo()
    }

    private class Rooms(private val songs: List<TrackSummary>) : TogetherRepository {
        var members = mutableSetOf<ULong>()
        var order = emptyList<ULong>()
        var command: RoomPlayback? = null
        var reports = 0
        override suspend fun room(owner: ULong) = if (owner in members) ListeningRoom("shared", members.map { "听众$it" }) else null
        suspend fun createRoom(owner: ULong): ListeningRoom { members.add(owner); return checkNotNull(room(owner)) }
        suspend fun joinRoom(owner: ULong, room: String, inviter: ULong) = createRoom(owner)
        override suspend fun connectPair(owner: ULong, room: String?, inviter: ULong?): RoomConnection {
            val existing = this.room(owner)
            val joined = existing ?: if (room == null) createRoom(owner) else joinRoom(owner, room, checkNotNull(inviter))
            return RoomConnection(joined, existing == null && room == null, room != null && joined.id != room)
        }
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

    private inner class PlayerTouches(val view: ImageComposeScene) {
        private var time = 0L
        fun frame() { time += 16_666_667L; view.render(time).close() }
        fun settle() { repeat(36) { frame() } }
        fun touch(type: PointerEventType, point: Offset) {
            view.sendPointerEvent(type, point, timeMillis = time / 1_000_000L, type = PointerType.Touch)
            frame()
        }
        fun drag(start: Offset, first: Offset, second: Offset? = null, steps: Int = 10, holdFrames: Int = 0) {
            val path = listOfNotNull(first, second)
            touch(PointerEventType.Press, start)
            var last = Offset.Zero
            for (end in path) {
                for (step in 1..steps) touch(PointerEventType.Move, start + last + (end - last) * (step.toFloat() / steps))
                last = end
            }
            repeat(holdFrames) { frame() }
            touch(PointerEventType.Release, start + last)
        }
        fun bounds(tag: String) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }.boundsInRoot
    }

    private fun withPlayerTouches(state: PlayerState, block: PlayerTouches.() -> Unit) {
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        try {
            PlayerTouches(view).block()
        } finally { view.close() }
    }

    @Test
    fun queueCanPauseARequestedTrackBeforeAudioStarts() {
        val audio = object : RequestedAudioController() {
            override val requestedPlayId get() = requests.value?.takeIf { it.play }?.selection?.id
            override fun setVolume(volume: Float) = Unit
            override suspend fun synchronize(player: PlayerState) = Unit
        }
        val songs = runBlocking { LocalIeyRepository.dailySongs() }
        val state = PlayerState(audio = audio).apply {
            play(songs.first(), songs)
            syncPlayback(5700, true)
            skip(1)
            queue = true
        }
        withPlayerTouches(state) {
            settle()
            assertTrue(view.hasText("正在缓冲"))
            assertFalse(state.playing)
            view.tap("暂停当前歌曲")
            assertNull(audio.requestedPlayId)
            assertEquals(0L, state.positionMs)
            state.togglePlayback()
            assertTrue(state.transportPlaying)
            state.playbackFailed("unavailable")
            assertFalse(state.transportPlaying)
        }
    }

    @Test
    fun desktopSearchEscapeDismissesSuggestionsThenReleasesPlaybackKeys() = runBlocking {
        val repository = object : IeyRepository by LocalIeyRepository, SearchSuggestions {
            override suspend fun searchTerms(query: String) = listOf("海边的歌", "海边日落")
        }
        val state = PlayerState(repository = repository).apply { query = "海边"; openSearch() }
        val keyboard = PlaybackKeyboard(mac = true)
        val view = scene(1200, 800, Gesture(), coroutineContext) {
            CompositionLocalProvider(LocalPlaybackKeyboard provides keyboard) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        suspend fun settle() = repeat(12) { yield(); time += 50_000_000L; view.render(time).close() }
        fun editor() = view.nodes().single { SemanticsActions.SetText in it.config }
        fun press(key: Key) {
            view.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            view.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        }
        try {
            settle()
            kotlinx.coroutines.delay(300)
            settle()
            assertTrue(view.hasText("海边日落"))
            press(Key.DirectionDown)
            settle()
            press(Key.Escape)
            settle()
            assertFalse(view.hasText("海边日落"))
            assertTrue(editor().config[SemanticsProperties.Focused])
            val space = KeyEvent(Key.Spacebar, KeyEventType.KeyDown)
            assertNotNull(state.track)
            assertFalse(keyboard.handle(space, state, preview = false))
            press(Key.Escape)
            settle()
            assertFalse(editor().config[SemanticsProperties.Focused])
            val playing = state.playing
            assertTrue(keyboard.handle(space, state, preview = false))
            assertEquals(!playing, state.playing)
            assertEquals("海边", state.query)
            assertTrue(state.searchHistory.terms.isEmpty())
            val visit = state.currentVisit
            assertTrue(keyboard.handle(KeyEvent(Key.K, KeyEventType.KeyDown, isMetaPressed = true), state, preview = true))
            keyboard.handle(KeyEvent(Key.K, KeyEventType.KeyUp), state, preview = true)
            settle()
            assertTrue(editor().config[SemanticsProperties.Focused])
            assertSame(visit, state.currentVisit)
            assertEquals(androidx.compose.ui.text.TextRange(0, 2), editor().config[SemanticsProperties.TextSelectionRange])
            assertTrue(editor().config[SemanticsActions.InsertTextAtCursor].action!!(AnnotatedString("春日")))
            settle()
            assertEquals("春日", state.query)
        } finally { view.close() }
    }

    @Test
    fun searchEditorTracksHistorySelectionTypingAndClearing() {
        val state = PlayerState().apply { openSearch() }
        withPlayerTouches(state) {
            fun editor() = view.nodes().single { SemanticsActions.SetText in it.config }
            settle()
            state.query = "海边"
            settle()
            assertEquals("海边", editor().config[SemanticsProperties.EditableText].text)
            assertTrue(editor().config[SemanticsActions.SetText].action!!(AnnotatedString("海边的歌")))
            settle()
            assertEquals("海边的歌", state.query)
            view.tap("清除搜索词")
            settle()
            assertEquals("", state.query)
            assertTrue(editor().config[SemanticsProperties.Focused])
        }
    }

    @Test
    fun mobileSwipesNavigateLyricsAndQueueWithoutSkipping() {
        val state = PlayerState(expanded = 1f)
        withPlayerTouches(state) {
            repeat(30) { frame() }
            val origin = bounds("travel-sleeve")
            for (reduced in listOf(false, true)) {
                state.reduced = reduced
                repeat(4) { frame() }
                val before = state.track?.id
                fun swipe(dx: Float, steps: Int = 8, holdFrames: Int = 0) {
                    drag(origin.center, Offset(dx, 0f), steps = steps, holdFrames = holdFrames)
                    repeat(45) { frame() }
                    assertEquals(before, state.track?.id)
                }
                swipe(-24f)
                assertFalse(state.lyrics)
                swipe(-72f, steps = 18)
                assertFalse(state.lyrics)
                swipe(-72f, steps = 6, holdFrames = 8)
                assertFalse(state.lyrics)
                swipe(-72f, steps = 6)
                assertTrue(state.lyrics)
                assertFalse(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "stage-artist" })
                swipe(72f, steps = 6)
                assertFalse(state.lyrics)
                assertFalse(state.queue)
                swipe(140f)
                assertTrue(state.queue)
                state.queue = false
                repeat(45) { frame() }
            }
        }
    }

    @Test
    fun titleFeedbackFitsTheLabelAndLeavesTheMarginsFree() {
        val song = runBlocking { LocalIeyRepository.dailySongs().first() }.copy(name = "光")
        val state = PlayerState(expanded = 1f).apply { play(song, listOf(song)) }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(24) { time += 33_333_333L; view.render(time).close() }
        fun bounds(tag: String) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }.boundsInRoot
        fun tap(at: Offset) {
            view.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
            settle()
        }
        try {
            settle()
            val target = bounds("stage-title")
            assertTrue(target.width >= 48f && target.height >= 48f)
            assertTrue(target.bottom <= bounds("stage-artist").top)
            tap(Offset(55f, target.center.y))
            assertEquals(0, state.phonePage)
            tap(target.center)
            assertEquals(2, state.phonePage)
        } finally { view.close() }
    }

    @Test
    fun playerGesturesStayOnAxisAndCommitOnlyOnLanding() {
        val songs = runBlocking { LocalIeyRepository.dailySongs() }
        val state = PlayerState(expanded = 1f).apply { play(songs[2], songs) }
        withPlayerTouches(state) {
            settle()
            val version = state.selectionVersion
            val edge = Offset(12f, 390f)
            drag(edge, Offset(6f, -14f))
            settle()
            drag(edge, Offset(6f, -90f))
            settle()
            drag(edge, Offset(5f, 90f))
            settle()
            assertEquals(version, state.selectionVersion)
            drag(edge, Offset(46f, -230f), Offset(7f, -14f))
            settle()
            drag(edge, Offset(14f, -225f))
            repeat(3) { frame() }
            assertEquals(version, state.selectionVersion)
            touch(PointerEventType.Press, edge)
            repeat(10) { frame() }
            touch(PointerEventType.Release, edge)
            settle()
            assertEquals(version, state.selectionVersion)
            fun songDrag(up: Boolean, steps: Int, holdFrames: Int = 0) {
                val travel = bounds("stage-artist").bottom * .40f
                drag(Offset(12f, if (up) 510f else 240f), Offset(36f, if (up) -travel else travel),
                    steps = steps, holdFrames = holdFrames)
                settle()
            }
            songDrag(up = true, steps = 40)
            assertEquals(version, state.selectionVersion)
            songDrag(up = true, steps = 12, holdFrames = 8)
            assertEquals(version, state.selectionVersion)
            songDrag(up = true, steps = 12)
            assertEquals(version + 1, state.selectionVersion)
            assertEquals(songs[3].id, state.track?.id)
            songDrag(up = false, steps = 40)
            assertEquals(version + 1, state.selectionVersion)
            songDrag(up = false, steps = 12)
            assertEquals(songs[2].id, state.track?.id)
            val slider = view.nodes().first {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("播放进度") == true
            }.boundsInRoot
            drag(slider.center, Offset(88f, -15f))
            settle()
            assertEquals(0, state.phonePage)
            assertTrue(state.positionMs > 0)
            drag(slider.center, Offset(11f, -272f))
            settle()
            assertEquals(version + 2, state.selectionVersion)
            for (dest in listOf(1, 2, 1, 0, -1, 0)) {
                // In the queue drag on Now Playing. Individual song rows own both swipe directions.
                val y = if (state.phonePage == -1) bounds("queue-list").top - 86f else 335f
                drag(Offset(195f, y), Offset(if (state.phonePage < dest) -150f else 150f, 46f))
                settle()
                assertEquals(dest, state.phonePage)
            }
            assertEquals(version + 2, state.selectionVersion)
            drag(Offset(180f, 24f), Offset(20f, 512f))
            settle()
            assertEquals(0f, state.expansionTarget)
            state.openOnLyrics = true
            state.openPlayer()
            settle()
            assertEquals(1, state.phonePage)
        }
    }

    @Test
    fun handleAndCompactDockDistinguishFlicksFromHoldsAndReversals() {
        val songs = runBlocking { LocalIeyRepository.dailySongs() }
        val state = PlayerState(expanded = 1f).apply {
            reduced = true
            play(songs[2], songs)
        }
        withPlayerTouches(state) {
            fun swipe(start: Offset, delta: Offset, steps: Int, hold: Int = 0, reverse: Offset? = null) {
                drag(start, delta, reverse?.let { delta + it }, steps, hold)
                repeat(8) { frame() }
            }
            repeat(12) { frame() }
            val version = state.selectionVersion
            val top = Offset(185f, 24f)
            val pull = Offset(8f, 152f)
            swipe(top, pull, steps = 24)
            assertEquals(1f, state.expansionTarget)
            swipe(top, pull, steps = 9, hold = 8)
            assertEquals(1f, state.expansionTarget)
            swipe(top, Offset(8f, 490f), steps = 14, reverse = Offset(0f, -100f))
            assertEquals(1f, state.expansionTarget)
            swipe(top, pull, steps = 9)
            assertEquals(0f, state.expansionTarget)
            assertEquals(version, state.selectionVersion)

            val title = bounds("dock-title").center
            val skip = Offset(-38f, 4f)
            swipe(title, skip, steps = 15)
            swipe(title, skip, steps = 3, hold = 8)
            swipe(title, Offset(-108f, 2f), steps = 8, reverse = Offset(42f, 0f))
            assertEquals(version, state.selectionVersion)
            swipe(title, skip, steps = 3)
            assertEquals(songs[3].id, state.track?.id)
            swipe(title, -skip, steps = 3)
            assertEquals(songs[2].id, state.track?.id)
            assertEquals(version + 2, state.selectionVersion)
            assertEquals(0f, state.expansionTarget)
            touch(PointerEventType.Press, title)
            touch(PointerEventType.Release, title)
            repeat(8) { frame() }
            assertEquals(1f, state.expansionTarget)
        }
    }

    @Test
    fun phoneStartChoiceSurvivesPlayerRecreation() {
        val store = object : AppearanceStore {
            var saved = AppearanceSettings(reducedMotion = true)
            override fun read() = saved
            override fun save(settings: AppearanceSettings) { saved = settings }
        }
        val state = PlayerState(appearanceStore = store)
        val view = scene(360, 760, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle() = repeat(12) { time += 33_333_333L; view.render(time).close() }
        fun option(i: Int) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "player-start-$i"
        }
        try {
            settle()
            state.open(SettingsPane.Player.route)
            settle()
            assertTrue(option(0).config[SemanticsProperties.Selected])
            val point = option(1).boundsInRoot.center
            view.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Touch)
            view.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Touch)
            settle()
            assertTrue(option(1).config[SemanticsProperties.Selected])
            assertTrue(store.saved.openOnLyrics)
            val restored = PlayerState(appearanceStore = store)
            restored.openPlayer()
            assertEquals(1, restored.phonePage)
        } finally { view.close() }
    }

    @Test
    fun sharedSongsKeepArtworkAndLinks() {
        fun json(raw: String) = raw
        fun String.letter(owner: ULong, contacts: Boolean) =
            studio.iey.bindings.parseMessage(this, owner, contacts).toLetter()
        val card = json("""{"time":120,"msg":{"msg":"晚安","song":{"id":13,"name":"月光",
            "ar":[{"name":"甲"},{"name":"乙"}],"al":{"picUrl":"http://p2.music.126.net/b.jpg"}}}}""").letter(1u, false)
        assertEquals("晚安", card.text)
        assertEquals("月光", card.shared?.title)
        assertEquals("甲 / 乙", card.shared?.caption)
        assertEquals("https://p2.music.126.net/b.jpg", card.shared?.image)
        assertEquals("shared-song/13", sharedMusic(card.link!!)!!.route)
        val contact = json("""{"fromUser":{"userId":8},"toUser":{"userId":91,"nickname":"小叶"},
            "lastMsg":{"msg":"试试","song":{"id":23,"name":"雨"}},"newMsgCount":1}""").letter(8u, true)
        assertEquals(91uL, contact.sender?.id)
        assertEquals(1, contact.unread)
        assertEquals("https://music.163.com/song?id=23", contact.link)
    }

    @Test
    fun songDetailsRoundTripSurvivesNestedNavigation() = runBlocking<Unit> {
        val s = PlayerState(repository = LocalIeyRepository)
        val songs = LocalIeyRepository.dailySongs()
        s.play(songs.first(), songs)
        s.openPlayer()
        s.phonePage = 2
        val origin = s.currentVisit
        s.openFromListening("list/42", false, scrollIndex = 8, scrollOffset = 12)
        val visit = s.currentVisit
        assertTrue(visit.listeningReturn?.fromDetails == true)
        assertEquals(8, visit.listeningReturn?.scrollIndex)
        s.phonePage = 0
        s.open("album/21")
        s.pop()
        assertSame(visit, s.currentVisit)
        assertEquals(0f, s.expansionTarget)
        s.pop()
        assertSame(origin, s.currentVisit)
        assertEquals(1f, s.expansionTarget)
        assertEquals(2, s.phonePage)
        s.expansionTarget = 0f
        s.phonePage = 0
        s.open("list/42")
        s.pop()
        assertEquals(0f, s.expansionTarget)
    }

    @Test
    fun roomDecodersRespectAudienceAndKeepRecommendationIdentity() {
        val link = RoomInvitation("room_1", 92uL, multi = true)
        assertEquals(link, RoomInvitation.parse("来听歌 ${link.url()}"))
        assertNull(RoomInvitation.parse("https://example.org/?roomId=1&inviterUid=1"))
        fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
        val letter = json("""{"onlyCanSeeUserIds":[8],"roomId":"R","sendUid":42,"nickname":"明","sendTime":300,
            "imChatRoomMsgBody":{"text":"推歌"},"resourceInfo":{"resourceId":"243","title":"曲名"}}""")
        assertNull(letter.roomLetter("R", 9u))
        assertNull(letter.roomLetter("A", 8u))
        val card = assertNotNull(letter.roomLetter("R", 8u))
        assertEquals(243uL, card.songId)
        assertEquals("明", card.sender?.name)
        assertEquals("曲名", card.songTitle)
        val system = json("""{"id":99,"time":100,"msg":"分享歌曲","resourceInfo":
            {"songId":88,"title":"雨","artistName":["甲","乙"]}}""").roomLetter("R", 8u)
        assertNull(system?.sender)
        assertEquals("甲 / 乙", system?.songArtist)
    }

    @Test
    fun roomVotesBelongToOneEntryAndSurviveStaleSnapshots() {
        fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
        val playback = json("""{"playSong":{"songId":"8","songBizId":"1"},"playingSongZanCnt":12}""")
        val first = assertNotNull(playback.playingTrack())
        assertEquals(12L, first.likeCount)
        val liked = first.withVoteInfo(json("""{"liked":true,"songInfo":{"zanCnt":"13"}}"""))
        assertTrue(liked.liked)
        assertEquals(13L, playback.playingTrack(liked)?.likeCount)
        assertEquals(16L, json("""{"playingSongZanCnt":16}""").playingTrack(liked)?.likeCount)
        assertNull(json("""{"playSong":null}""").playingTrack(liked))
        val repeat = assertNotNull(json("""{"playSong":{"songId":8,"songBizId":"2"}}""").playingTrack(liked))
        assertNull(repeat.likeCount)
        assertFalse(repeat.liked)
        val queued = assertNotNull(json("""{"songInfo":{"resourceId":8,"bizId":"2","upCnt":"3",
            "zanCnt":15},"uped":true}""").roomTrack())
        assertTrue(queued.upvoted)
        assertEquals(3L, queued.upCount)
        assertEquals(15L, queued.likeCount)
    }

    @Test
    fun votesDoNotLockTheRoomOrDoubleCountAcknowledgements() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val gate = CompletableDeferred<Unit>()
        val called = mutableListOf<String>()
        val snapshot = Json.parseToJsonElement("""{"multiLtRoomSnapshot":{"roomId":"R","roomPlaySongInfo":{
            "playSong":{"songId":"${songs.first().id}","songBizId":"now"},"playingSongZanCnt":11}}}""").jsonObject
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject) = when (action) {
                "status" -> snapshot
                "heartbeat" -> snapshot.obj("multiLtRoomSnapshot")
                "songInfo" -> {
                    assertEquals("now", parameters.text("songBizId"))
                    Json.parseToJsonElement("""{"songInfo":{"zanCnt":12}}""").jsonObject
                }
                "waiting" -> Json.parseToJsonElement("""{"songLists":[
                    {"songInfo":{"resourceId":8,"bizId":"a","upCnt":2}},
                    {"songInfo":{"resourceId":8,"bizId":"b","upCnt":0}}]}""").jsonObject
                "operate" -> {
                    called += "${parameters.text("operate")}:${parameters.text("bizId")}"
                    gate.await()
                    if (parameters.text("bizId") == "b") throw RoomRejected("不能顶歌")
                    buildJsonObject { put("result", true) }
                }
                else -> buildJsonObject {}
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(songs.first(), songs)
        val session = checkNotNull(state.together)
        session.refresh()
        val job = launch { session.follow() }
        suspend fun until(done: () -> Boolean) = kotlinx.coroutines.withTimeout(3000) {
            while (!done()) yield()
        }
        try {
            until { session.waiting.size == 2 && session.multi?.current?.likeCount == 12L }
            val current = assertNotNull(session.multi?.current)
            val (a, b) = session.waiting
            session.vote(current, queue = false)
            session.vote(current, queue = false)
            session.vote(a, queue = true)
            until { called.size >= 2 }
            assertFalse(session.busy)
            assertTrue(session.voting(a) && session.voting(current))
            assertFalse(session.voting(b))
            assertEquals(setOf("3:now", "2:a"), called.toSet())
            gate.complete(Unit)
            until { !session.voting(a) && !session.voting(current) }
            assertEquals(13L, session.multi?.current?.likeCount)
            assertTrue(session.multi?.current?.liked == true)
            assertEquals(3L, session.waiting.first().upCount)
            session.vote(a, queue = true)
            session.vote(current, queue = false)
            session.vote(b, queue = true)
            until { !session.voting(b) && !session.voting(current) }
            assertEquals(14L, session.multi?.current?.likeCount)
            assertEquals(1, called.count { it == "2:a" })
            assertEquals(2, called.count { it == "3:now" })
            assertEquals(0L, session.waiting.last().upCount)
            assertFalse(session.waiting.last().upvoted)
            assertEquals("不能顶歌", state.notice?.message)
            session.visible = true
            session.vote(b, queue = true)
            until { !session.voting(b) }
            assertEquals("不能顶歌", session.voteError)
            assertNull(session.message)
            assertFalse(session.busy)
        } finally { job.cancel() }
    }

    @Test
    fun rejectedMultiInvitationKeepsTheOriginalLinkForRetry() = runBlocking {
        val invite = RoomInvitation("abc_1700000000000", 8_000_000_001uL, multi = true)
        val joins = mutableListOf<JsonObject>()
        val rooms = Rooms(LocalIeyRepository.dailySongs())
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                assertEquals("join", action)
                joins += parameters
                return when (joins.size) {
                    1 -> throw RoomRejected("暂时无法使用一起听功能")
                    2 -> throw RoomRejected("房间已满")
                    else -> buildJsonObject { putJsonObject("multiLtRoomSnapshot") { put("roomId", invite.room) } }
                }
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        val session = checkNotNull(state.together)
        session.invitation = RoomInvitation.parse(invite.url())
        session.enter(session.invitation)
        assertEquals("网易云暂未允许加入该房间，请稍后重试", session.message)
        assertNull(session.room)
        assertFalse(session.busy)
        assertEquals(invite, session.invitation)
        assertEquals(invite.room, joins.single().text("roomId"))
        assertEquals(invite.inviter.toString(), joins.single().text("inviterUid"))
        assertEquals(JsonPrimitive(true), joins.single()["agree"])
        session.enter(session.invitation)
        assertEquals("房间已满", session.message)
        session.enter(session.invitation)
        assertEquals(3, joins.size)
        assertEquals(1, joins.distinct().size)
        assertEquals(invite.room, session.room?.id)
        assertNull(session.invitation)
        assertNull(session.message)
    }

    @Test
    fun phoneLobbyStartsWithTheCurrentSongInOneTap() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                if (action == "match" || action == "create") calls += action to parameters
                if (action == "create") return Json.parseToJsonElement("""{"multiLtRoomSnapshot":{"roomId":"R",
                    "multiRoomInfoDTO":{"chatRoomId":"9","roomUsers":[{"userId":8,"nickname":"我"}]}}}""").jsonObject
                return buildJsonObject {}
            }
        }
        val state = PlayerState(repository = repo).apply {
            reduced = true
            libraryRequests.values.forEach { it() }
        }
        val session = checkNotNull(state.together)
        session.match()
        val local = songs.first().copy(id = DeviceIdBase + 1u)
        state.play(local, listOf(local))
        session.createMulti(public = false)
        assertTrue(calls.isEmpty())
        state.play(songs.first(), songs)
        state.openPlayer()
        session.open()
        val view = scene(360, 760, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false, playbackHosted = true) }
        }
        var time = 0L
        suspend fun settle() = repeat(16) { yield(); time += 33_333_333L; view.render(time).close() }
        try {
            settle()
            val labels = listOf("创建多人房间", "创建双人房间", "匹配听友", "粘贴链接加入").map { label ->
                view.nodes().single { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
                }.boundsInRoot
            }
            assertEquals(1, labels.map { it.left }.distinct().size)
            val spacing = labels.zipWithNext { a, b -> b.center.y - a.center.y }
            assertEquals(1, spacing.distinct().size, labels.toString())
            fun enterLink(value: String) {
                val input = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "room-invite" }
                assertTrue(input.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
            }
            enterLink("https://example.org")
            settle()
            assertFalse(view.hasText("加入"))
            view.tap("清空邀请链接")
            settle()
            assertTrue(view.hasText("粘贴链接加入"))
            enterLink(RoomInvitation("R", 42uL, multi = true).url())
            settle()
            assertTrue(view.hasText("加入"))
            assertTrue(calls.isEmpty())
            enterLink("")
            settle()
            val lobby = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "listening-sidebar" }.boundsInRoot
            assertTrue(lobby.height in 260f..360f && lobby.bottom == 760f, lobby.toString())
            view.chooseItem("匹配听友")
            settle()
            assertTrue(view.hasText("取消匹配"))
            assertEquals("match", calls.single().first)
            assertEquals(songs.first().id, calls.single().second.id("songId"))
            view.chooseItem("取消匹配")
            settle()
            state.play(songs[1], songs)
            settle()
            view.chooseItem("创建多人房间")
            settle()
            assertEquals(listOf("match", "create"), calls.map { it.first })
            assertEquals(songs[1].id, calls.last().second.id("songId"))
            assertEquals("1", calls.last().second.text("type"))
            assertEquals("R", session.multi?.id)
            session.leave()
            settle()
            view.chooseItem("公开")
            settle()
            assertEquals(2, calls.size)
            view.chooseItem("创建多人房间")
            settle()
            assertEquals("2", calls.last().second.text("type"))
            assertEquals(3, calls.size)
        } finally { view.close() }
    }

    @Test
    fun naturalEndInSoloMultiRoomFollowsTheNextServerEntryWithoutSkipping() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val first = songs[0]
        val next = songs[2] // not the local queue's next song
        var beats = 0
        var operations = 0
        fun snapshot(song: TrackSummary, entry: Int) = Json.parseToJsonElement("""{
            "roomId":"solo","heartBeatDuration":30,"multiLtRoomUserAgg":{"onlineNums":1},
            "roomPlaySongInfo":{"playedTime":100,"version":$entry,"forceSync":true,
            "playSong":{"songId":"${song.id}","songBizId":"$entry"}}}""").jsonObject
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject =
                when (action) {
                    "create", "status" -> snapshot(first, 1)
                    "heartbeat" -> when (++beats) {
                        1, 2 -> snapshot(first, 1) // the first refresh still returns the finished entry
                        3 -> Json.parseToJsonElement("""{"heartBeatDuration":30,"roomPlaySongInfo":{"playSong":null}}""").jsonObject
                        else -> snapshot(next, 2)
                    }
                    "operate" -> { operations++; buildJsonObject {} }
                    else -> buildJsonObject {}
                }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(first, songs)
        val session = checkNotNull(state.together)
        session.createMulti(public = false)
        val job = launch { session.follow() }
        try {
            kotlinx.coroutines.withTimeout(2000) { while (beats == 0) yield() }
            assertEquals(1, session.multi?.count)
            state.finishTrack()
            kotlinx.coroutines.withTimeout(3500) {
                while (state.track?.id == first.id) {
                    assertFalse(state.playing, "The completed entry must not restart")
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(next.id, state.track?.id)
            assertTrue(state.playing)
            assertEquals(0, operations)
            assertEquals(4, beats)
        } finally { job.cancel() }
    }

    @Test
    fun previewEndOnlyRequestsOneSkipForTheConfirmedSoloEntry() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val song = songs.first()
        suspend fun checkRoom(count: Int?, entry: String, expected: Int) {
            var finished = false
            var checks = 0
            var beats = 0
            val requests = mutableListOf<JsonObject>()
            fun reply(key: String, online: Int?) = Json.parseToJsonElement("""{
                "roomId":"solo","heartBeatDuration":30,"multiLtRoomUserAgg":{"onlineNums":$online},
                "roomPlaySongInfo":{"playedTime":30000,"songDuration":180000,
                "playSong":{"songId":"${song.id}","songBizId":"$key"}}}""").jsonObject
            val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion {
                override suspend fun listener() = Listener(8u, "我", null)
                override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject =
                    when (action) {
                        "create" -> reply("A", 1)
                        "heartbeat" -> { beats++; reply("A", 1) }
                        "status" -> { checks++; if (finished) reply(entry, count) else reply("A", 1) }
                        "operate" -> { requests += parameters; buildJsonObject {} }
                        else -> buildJsonObject {}
                    }
            }
            val state = PlayerState(repository = repo)
            state.libraryRequests.values.forEach { it() }
            state.play(song, songs)
            val session = checkNotNull(state.together)
            session.createMulti(public = false)
            val job = launch { session.follow() }
            try {
                kotlinx.coroutines.withTimeout(2000) {
                    while (checks == 0) yield()
                    state.resolved(StreamResolution(song.id, null, null, null, TrialRange(0, 30000), Availability.TrialOnly))
                    finished = true
                    state.finishTrack()
                    while (checks < 2) yield()
                    val previous = beats
                    state.finishTrack()
                    while (beats == previous) yield()
                }
                assertEquals(expected, requests.size)
                requests.forEach {
                    assertEquals("4", it.text("operate"))
                    assertEquals("A", it.text("bizId"))
                }
            } finally { job.cancel() }
        }
        checkRoom(1, "A", 1)
        checkRoom(2, "A", 0)
        checkRoom(null, "A", 0)
        checkRoom(1, "B", 0)
    }

    @Test
    fun multiRoomControlsUseTheServerQueueAndKeepRejectedDraft() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val rooms = Rooms(songs)
        val song = songs[2]
        val snapshot = Json.parseToJsonElement("""{"multiLtRoomSnapshot":{"roomId":"R",
            "multiRoomInfoDTO":{"chatRoomId":"900","roomUsers":[{"userId":8,"nickname":"我"}]},
            "roomPlaySongInfo":{"playedTime":10000,"version":11,
            "playSong":{"songId":"${song.id}","songBizId":"1"}}}}""").jsonObject
        var joined = false
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                calls += action to parameters
                return when (action) {
                    "match" -> buildJsonObject { put("maxWaitTimeMills", 30000) }
                    "status", "create", "join" -> snapshot
                    "heartbeat" -> snapshot.obj("multiLtRoomSnapshot")
                    "members" -> if (joined) Json.parseToJsonElement("""{"multiLtRoomUserDTOList":[
                        {"userId":8,"nickname":"我"},{"userId":22,"nickname":"听友"},
                        {"userId":33,"nickname":"已离开","leave":true}]}""").jsonObject else buildJsonObject {}
                    "waiting" -> Json.parseToJsonElement("""{"songLists":[
                        {"songInfo":{"resourceId":66,"bizId":"2"},"selfRcmd":true},
                        {"songInfo":{"resourceId":66,"bizId":"3"},"selfRcmd":false}]}""").jsonObject
                    "history" -> Json.parseToJsonElement("""{"records":[
                        {"sendUid":22,"sendTime":123,"msg":"第一句"},{"sendUid":22,"sendTime":123,"msg":"第二句"}]}""").jsonObject
                    "operate" -> {
                        if (parameters.text("operate") == "1" && parameters.id("songId") == song.id) throw RoomRejected("1 分钟以后可以将这首歌推到播放列表哦")
                        buildJsonObject { }
                    }
                    "send" -> {
                        if (calls.count { it.first == "send" } == 1) error("频率限制")
                        buildJsonObject { put("result", true) }
                    }
                    else -> buildJsonObject { }
                }
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(songs.first(), songs)
        val session = checkNotNull(state.together)
        session.match()
        assertTrue(session.matching)
        assertEquals(songs.first().id, calls.last().second.id("songId"))
        session.cancelMatch()
        assertFalse(session.matching)
        state.play(songs[1], songs)
        session.createMulti(public = true)
        assertEquals(songs[1].id, calls.last().second.id("songId"))
        assertEquals("2", calls.last().second.text("type"))
        assertEquals("R", session.multi?.id)
        val job = launch { session.follow() }
        try {
            kotlinx.coroutines.withTimeout(3000) {
                while (session.waiting.isEmpty() || session.messages.isEmpty()) yield()
            }
            assertEquals(song.id, state.track?.id)
            assertEquals(2, session.messages.size)
            assertEquals(listOf(8uL), session.members.map { it.id })
            joined = true
            session.refreshMembers()
            assertEquals(listOf(8uL, 22uL), session.members.map { it.id })
            assertEquals(listOf("2", "3"), session.waiting.map { it.businessId })
            session.operate(7, 66u, "3")
            assertTrue(calls.none { it.first == "operate" })
            session.operate(7, 66u, "2")
            assertEquals("2", calls.last().second.text("bizId"))
            session.recommend(song)
            assertEquals("1 分钟以后可以将这首歌推到播放列表哦", session.message)
            val added = mutableListOf<ULong>()
            val start = calls.size
            session.addSongs(listOf(songs[0], songs[0], song, songs[1])) { added += it.id }
            assertEquals(listOf(songs[0].id), added)
            assertEquals(listOf(songs[0].id, song.id),
                calls.drop(start).filter { it.first == "operate" }.map { checkNotNull(it.second.id("songId")) })
            assertEquals("1 分钟以后可以将这首歌推到播放列表哦", session.message)
            assertFalse(session.busy)
            session.draft = "测试"
            session.sendChat()
            assertEquals("测试", session.draft)
            assertEquals("900", calls.last().second.text("chatroomId"))
            val full = "第一行 🎧\n一緒に聴こう \"quoted\" \\ ".padEnd(98, '歌') + "🎵"
            session.draft = full + "多"
            session.sendChat()
            assertEquals(full + "多", session.draft)
            assertEquals(1, calls.count { it.first == "send" })
            for (line in listOf(full, "连发 A", "连发 B")) {
                session.draft = line
                session.sendChat()
                assertEquals("", session.draft)
                val params = calls.last { it.first == "send" }.second
                assertEquals(line, Json.parseToJsonElement(checkNotNull(params.text("msgBody"))).jsonObject.text("msg"))
                assertEquals("R", Json.parseToJsonElement(checkNotNull(params.text("clientExt"))).jsonObject.text("roomId"))
            }
            assertEquals(4, calls.count { it.first == "send" })
            state.skip(1)
            kotlinx.coroutines.withTimeout(3000) {
                while (calls.none { it.first == "operate" && it.second.text("operate") == "4" }) yield()
            }
            assertEquals(song.id, state.track?.id)
            session.leave()
            assertNull(session.multi)
            assertTrue(session.messages.isEmpty())
        } finally { job.cancel() }
    }

    @Test
    fun joiningOnTheRestoredSongReplacesTheLocalResumePosition() = runBlocking<Unit> {
        val song = LocalIeyRepository.dailySongs().first()
        val store = object : PlaybackSessionStore {
            override suspend fun read(owner: String) =
                PlaybackSession(SavedQueue(listOf(song)), Playhead(song.id, 18_186))
            override suspend fun save(owner: String, value: PlaybackSession) {}
            override suspend fun clear(owner: String) {}
        }
        val audio = object : RequestedAudioController() {
            override fun setVolume(volume: Float) {}
            override suspend fun synchronize(player: PlayerState) {}
        }
        val state = PlayerState(audio = audio, sessionStore = store).apply { autoResume = false }
        val observer = launch { state.observePlaybackSession() }
        try {
            yield()
            assertEquals(18_186L, state.positionMs)
            state.applyRoomPlayback(song, true, 45_000)
            state.syncPlayback(46_000, true)
            state.togglePlayback()
            val request = assertNotNull(audio.requests.value)
            assertFalse(request.play)
            assertEquals(45_000L, request.seekMs)
        } finally {
            observer.cancel()
        }
    }

    @Test
    fun pairSkipDoesNotPublishThePreviousPlayheadToAnInlineReceiver() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val rooms = Rooms(songs)
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms {
            override suspend fun listener() = Listener(8u, "我", null)
        }
        val audio = object : RequestedAudioController() {
            override fun setVolume(volume: Float) = Unit
            override suspend fun synchronize(player: PlayerState) = Unit
        }
        val state = PlayerState(repository = repo, audio = audio)
        state.libraryRequests.values.forEach { it() }
        state.play(songs.first(), songs)
        state.syncPlayback(48_000, true)
        val session = checkNotNull(state.together)
        session.enter(null)
        val job = launch(Dispatchers.Unconfined) { session.follow() }
        try {
            assertEquals(1, rooms.reports)
            state.skip(1)
            assertEquals(1, rooms.reports)
            state.syncPlayback(73, true)
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            kotlinx.coroutines.withTimeout(1000) { while (rooms.reports < 2) yield() }
            assertEquals(state.track?.id, rooms.command?.song)
            assertTrue(checkNotNull(rooms.command).position in 73L..1000L)
        } finally { job.cancel() }
    }

    @Test
    fun pairWaitsForPeerAndPublishesOneOrderedBatchWithoutSkipping() = runBlocking {
        val tracks = LocalIeyRepository.dailySongs()
        val rooms = Rooms(tracks)
        val calls = mutableListOf<String>()
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                calls += action
                if (action == "pairAccess") return buildJsonObject {}
                if (rooms.members.size == 1) return Json.parseToJsonElement("""{"roomInfo":{"roomId":"shared",
                    "chatRoomId":"7","roomUsers":[{"userId":8,"nickname":"我"}]}}""").jsonObject
                return Json.parseToJsonElement("""{"roomInfo":{"roomId":"shared","chatRoomId":"7",
                    "roomUsers":[{"userId":8,"nickname":"我"},{"userId":9,"nickname":"好友"}]}}""").jsonObject
            }
        }
        val state = PlayerState(repository = repo)
        state.libraryRequests.values.forEach { it() }
        state.play(tracks[0], tracks.take(2))
        val session = checkNotNull(state.together)
        rooms.createRoom(8u)
        session.refresh()
        val job = launch { session.follow() }
        try {
            repeat(5) { yield() }
            assertNull(session.chatError)
            assertFalse(session.canChat)
            assertFalse("pairAccess" in calls)
            session.addSongs(listOf(tracks[4], tracks[2], tracks[4])) {}
            assertEquals(listOf(0, 1, 4, 2).map { tracks[it].id }, rooms.order)
            assertEquals(rooms.order, state.upcoming.map { it.id })
            assertEquals(tracks[0].id, state.track?.id)
        } finally {
            job.cancel()
            job.join()
        }
        rooms.createRoom(9u)
        session.enter(null)
        val ended = CompletableDeferred<Unit>()
        val incoming = Letter(Correspondent(9u, "好友"), "听到了", 900, messageId = "received")
        val posted = Letter(Correspondent(8u, "我"), "双人 🎧\n一緒に".padEnd(18, '歌') + "🎵", 920, messageId = "sent")
        val sent = mutableListOf<String>()
        val stream = kotlinx.coroutines.channels.Channel<PairEvent>(8)
        session.pairChat = object : PairChat {
            override fun events(target: PairTarget, access: JsonObject) = kotlinx.coroutines.flow.flow {
                try {
                    assertEquals("shared", target.room)
                    assertEquals("7", target.chat)
                    assertEquals(9uL, target.peer?.id)
                    emit(PairEvent.Connected(true))
                    emit(PairEvent.Lines(listOf(incoming, incoming)))
                    emit(PairEvent.Lines(listOf(incoming), history = true))
                    for (event in stream) emit(event)
                } finally { ended.complete(Unit) }
            }
            override suspend fun send(target: PairTarget, text: String): Letter {
                sent += text
                if (text == "拒绝") error("未送达")
                return posted
            }
        }
        val again = launch { session.follow() }
        try {
            kotlinx.coroutines.withTimeout(2000) { while (session.messages.isEmpty()) yield() }
            assertTrue(session.canChat)
            assertEquals(1, session.unread)
            assertEquals(1, calls.count { it == "pairAccess" })
            session.draft = "拒绝"
            session.sendChat()
            assertEquals("拒绝", session.draft)
            session.draft = posted.text + "多"
            session.sendChat()
            assertEquals(posted.text + "多", session.draft)
            session.draft = posted.text
            session.sendChat()
            assertEquals(listOf("拒绝", posted.text), sent)
            assertEquals("", session.draft)
            stream.send(PairEvent.Lines(listOf(posted.copy(time = 921))))
            stream.send(PairEvent.Connected(false))
            kotlinx.coroutines.withTimeout(2000) { while (session.canChat) yield() }
            assertEquals(listOf(incoming, posted), session.messages)
            stream.send(PairEvent.Connected(true))
            stream.send(PairEvent.Revoked("sent"))
            kotlinx.coroutines.withTimeout(2000) { while (session.messages.size > 1) yield() }
            assertTrue(session.canChat)
            session.leave()
            kotlinx.coroutines.withTimeout(2000) { ended.await() }
            assertTrue(session.messages.isEmpty())
        } finally { again.cancel() }
    }

    @Test
    fun pairMessagesMustBelongToTheCurrentRoomAndListener() {
        val target = PairTarget("new", "7", 500, Correspondent(8u, "我"), Correspondent(9u, "听友"))
        fun parse(ext: String?, time: Long = 800, channel: String = "7") =
            target.line(channel, "123", false, "你好", time, ext, history = true)
        assertNull(parse("""{"clientExt":{"roomId":"old"}}"""))
        assertNull(parse("""{"clientExt":{"roomId":"new"}}""", 400))
        assertNull(parse("""{"clientExt":{"roomId":"new"}}""", channel = "8"))
        assertNull(parse(null))
        assertNull(parse("""{"serverExt":{"userId":20}}"""))
        assertEquals(9uL, parse("""{"clientExt":{"roomId":"new"}}""")?.sender?.id)
        assertEquals("你好", parse("""{"serverExt":{"userId":9}}""")?.text)
    }

    @Test
    fun songTotalsSurviveRecentListEvictionUntilCleared() = runBlocking {
        val track = LocalIeyRepository.dailySongs().first()
        val history = ListeningHistory(null)
        history.record(track, 1000, 1)
        history.credit(track.id, 13)
        history.record(track, 3000, 1)
        repeat(100) { history.record(track.copy(id = track.id + it.toULong() + 1u), 4000L + it) }
        assertTrue(history.value.plays.none { it.track.id == track.id })
        history.record(track, 4500, 2)
        history.enable(false)
        history.credit(track.id, 100)
        history.record(track, 5000, 3)
        assertEquals(SongStats(1000, 2, 13), history.value.stats(track.id))
        history.clear()
        assertEquals(LocalPlayHistory(enabled = false), history.value)
    }

    @Test
    fun detailBackPreviewsLyricsAndCancelRetainsTheSong() {
        val gesture = Gesture(NavigationEvent.EDGE_RIGHT)
        val songs = runBlocking { LocalIeyRepository.dailySongs() }
        val state = PlayerState().apply {
            play(songs.first(), songs)
            openPlayer()
            phonePage = 2
        }
        val view = scene(390, 844, gesture) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle(n: Int = 24) = repeat(n) { time += 33_333_333L; view.render(time).close() }
        fun details() = view.nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "song-details" }
        try {
            settle()
            val initial = assertNotNull(details()).boundsInRoot.left
            gesture.start()
            gesture.progress(.5f)
            settle(3)
            assertTrue(assertNotNull(details()).boundsInRoot.left > initial + 100)
            gesture.cancel()
            settle()
            assertEquals(2, state.phonePage)
            assertEquals(initial, assertNotNull(details()).boundsInRoot.left, 1f)
            gesture.start()
            gesture.progress(.65f)
            gesture.finish()
            settle()
            assertEquals(1, state.phonePage)
            assertNull(details())
            assertEquals(songs.first().id, state.track?.id)
        } finally { view.close() }
    }

    @Test
    fun roomSubmitsSelectedSongsAndKeepsChatDraftWhenNavigating() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val snapshot = Json.parseToJsonElement("""{"multiLtRoomSnapshot":{"roomId":"test",
            "multiRoomInfoDTO":{"chatRoomId":"9","roomUsers":[{"userId":8,"nickname":"测试用户"}]},
            "roomPlaySongInfo":{"playSong":{"songId":"${songs.first().id}","songBizId":"now"}}}}""").jsonObject
        val submitted = mutableListOf<ULong>()
        val listSongs = List(47) { songs.first().copy(id = (it + 50000).toULong()) }
        val album = CatalogEntry(777u, "测试专辑", null)
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by Rooms(songs), CompanionRepository by emptyCompanion,
            SavedCatalogRepository {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int) =
                PlaylistDetail(PlaylistSummary(id, "长歌单", 47), null, listSongs.size, offset, listSongs.drop(offset).take(limit))
            override suspend fun savedCatalog(kind: SavedMedia, offset: Int, limit: Int) = CatalogSlice(listOf(album), false)
            override suspend fun albumDetail(id: ULong) = CatalogDetail(album, listOf(songs.last()))
            override suspend fun catalogSaved(kind: SavedMedia, id: ULong) = true
            override suspend fun setCatalogSaved(owner: ULong, kind: SavedMedia, id: ULong, saved: Boolean) {}
            override suspend fun listener() = Listener(8u, "测试用户", null)
            override suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject {
                if (action == "operate") submitted += checkNotNull(parameters.id("songId"))
                return snapshot
            }
        }
        val state = PlayerState(repository = repo).apply {
            libraryRequests.values.forEach { it() }
            play(songs.first(), songs)
            openPlayer()
            showPane(ListeningPane.Room)
        }
        val session = checkNotNull(state.together)
        session.refresh()
        session.draft = "写到一半"
        session.messages = listOf(Letter(null, "大家也可能喜欢《雨》", 9, songId = 66u, songTitle = "雨"),
            Letter(Correspondent(23u, "听友"), "一起听歌", 10))
        val gesture = Gesture()
        val view = scene(360, 760, gesture, coroutineContext.minusKey(kotlinx.coroutines.Job)) {
            CompositionLocalProvider(LocalMobileUi provides true, LocalMusicLinks provides MusicLinkAction(false) { _, _ -> }) {
                IeyApp(state, runClock = false, playbackHosted = true)
            }
        }
        var time = 0L
        suspend fun settle() = repeat(20) { yield(); time += 33_333_333L; view.render(time).close() }
        fun tag(name: String) = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        suspend fun back() { gesture.start(); gesture.progress(.6f); gesture.finish(); settle() }
        try {
            settle()
            assertTrue(view.hasText("一起听歌"))
            assertFalse(view.hasText("房间推荐"))
            view.chooseItem("动态")
            settle()
            assertTrue(view.hasText("房间推荐"))
            assertFalse(session.readingChat)
            view.chooseItem("聊天")
            settle()
            assertTrue(session.readingChat)
            assertTrue(tag("room-tab-1").boundsInRoot.bottom < tag("chat-draft").boundsInRoot.top)
            view.chooseItem("队列")
            settle()
            assertTrue(view.hasText("还没有待播歌曲"))
            assertFalse(session.readingChat)
            session.unread = 2
            settle()
            assertTrue(view.hasText("聊天 2"))
            view.tap("点歌")
            settle()
            fun clickTag(name: String) {
                val point = tag(name).boundsInRoot.center
                view.sendPointerEvent(PointerEventType.Press, point)
                view.sendPointerEvent(PointerEventType.Release, point)
            }
            clickTag("room-song-${songs[1].id}")
            settle()
            assertTrue(view.hasText("已添加"))
            clickTag("room-song-${songs[2].id}")
            settle()
            assertTrue(view.hasText("多选"))
            val pickRow = "room-song-${songs[3].id}"
            assertNull(tag(pickRow).config.getOrNull(SemanticsProperties.Selected))
            view.chooseItem("多选")
            settle()
            assertEquals(false, tag(pickRow).config.getOrNull(SemanticsProperties.Selected))
            clickTag(pickRow)
            settle()
            assertEquals(true, tag(pickRow).config.getOrNull(SemanticsProperties.Selected))
            view.chooseItem("取消")
            settle()
            assertNull(tag(pickRow).config.getOrNull(SemanticsProperties.Selected))
            view.chooseItem("多选")
            settle()
            clickTag(pickRow)
            settle()
            assertTrue(view.hasText("添加 1 首"))
            view.chooseItem("我的歌单")
            settle()
            clickTag("room-collection-${state.userLists.first().id}")
            settle()
            view.chooseItem("全选歌单")
            settle()
            assertTrue(view.hasText("添加 48 首"))
            back()
            assertTrue(view.hasText("添加 48 首"))
            assertTrue(view.hasText("我的歌单"))
            view.chooseItem("收藏专辑")
            settle()
            clickTag("room-collection-${album.id}")
            settle()
            view.chooseItem("全选")
            settle()
            submitted.clear()
            view.chooseItem("添加 49 首")
            settle()
            assertEquals((listOf(songs[3]) + listSongs + songs.last()).map { it.id }, submitted)
            back()
            back()
            view.chooseItem("聊天 2")
            settle()
            assertEquals(0, session.unread)
            view.chooseItem("1 人在线")
            settle()
            assertTrue(view.hasText("测试用户"))
            back()
            assertEquals("写到一半", tag("chat-draft").config[SemanticsProperties.EditableText].text)
            view.tap("收起一起听")
            settle()
            assertFalse(session.visible)
            assertNotNull(session.room)
            clickTag("room-entry")
            settle()
            assertTrue(session.visible)
            assertEquals("写到一半", tag("chat-draft").config[SemanticsProperties.EditableText].text)
        } finally { view.close() }
    }

    @Test
    fun sidebarSoftensOnlyDistantLyricsWhenEnabled() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val state = PlayerState().apply {
            play(songs.first(), songs)
            loadLyrics(songs.first().id)
            seekMs(songs.first().durationMs / 2)
        }
        val view = scene(370, 774, Gesture()) { Lyrics(state, compact = true, pinned = true) }
        var time = 0L
        fun render(blur: Boolean): org.jetbrains.skia.Bitmap {
            state.lyricBlur = blur
            repeat(30) { time += 33_333_333L; view.render(time).close() }
            return view.render(time).use { org.jetbrains.skia.Bitmap.makeFromImage(it) }
        }
        try {
            render(false).use { clear ->
                render(true).use { soft ->
                    val current = view.nodes().single { it.config.getOrNull(SemanticsProperties.Selected) == true }.boundsInRoot
                    fun differs(y: Int) = (0 until clear.width).any { x -> clear.getColor(x, y) != soft.getColor(x, y) }
                    assertFalse((current.top.toInt() until current.bottom.toInt()).any(::differs))
                    assertTrue((0 until current.top.toInt()).any(::differs))
                    assertTrue((current.bottom.toInt() until clear.height).any(::differs))
                }
            }
        } finally { view.close() }
    }

    @Test
    fun desktopNavigationKeepsOneAxisAndRespectsPinnedHistory() = runBlocking<Unit> {
        val state = PlayerState().apply {
            libraryRequests.values.forEach { it() }
            val songs = LocalIeyRepository.dailySongs()
            play(songs.first(), songs)
        }
        val view = scene(1440, 900, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) { IeyApp(state, runClock = false) }
        var time = 0L
        suspend fun settle() {
            repeat(16) { yield(); time += 60_000_000L; view.render(time).close() }
        }
        fun rail() = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "navigation-rail" }.subtree()
        fun axis(tag: String) = rail().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot.center.x
        fun labels() = rail().filter { SemanticsProperties.Text in it.config }
        try {
            settle()
            val cover = rail().first { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("rail-art-") == true }
            for (label in listOf("首页", "发现", "我的", "设置")) {
                assertEquals(cover.boundsInRoot.center.x, axis("rail-icon-$label"), 1f, label)
            }
            val text = labels().filterNot { it.config[SemanticsProperties.Text].first().text in listOf("我的歌单", "推荐歌单") }
            text.forEach { assertEquals(text.first().boundsInRoot.left, it.boundsInRoot.left, 1f) }
            val home = rail().single { it.config.getOrNull(SemanticsProperties.TestTag) == "rail-icon-首页" }.id
            suspend fun frame(): Float {
                yield()
                time += 16_666_667L
                view.render(time).close()
                val nodes = rail()
                val icon = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "rail-icon-首页" }
                assertEquals(home, icon.id)
                assertEquals(42f, icon.boundsInRoot.center.x, 1f)
                assertEquals(1, nodes.count { it.config.getOrNull(SemanticsProperties.Selected) == true })
                return nodes.first().boundsInRoot.width
            }
            fun toggle(label: String) {
                val button = rail().single { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            }
            toggle("收起导航")
            val widths = List(13) { frame() }
            assertTrue(widths.any { it > 84f && it < 224f }, widths.toString())
            settle()
            assertEquals(axis("profile-settings-button"), axis("rail-icon-首页"), 1f)
            view.tap("展开导航")
            var mid = 84f
            for (i in 1..12) {
                mid = frame()
                if (mid >= 120f) break
            }
            assertTrue(mid in 120f..205f)
            view.tap("收起导航")
            view.sendPointerEvent(PointerEventType.Move, Offset(400f, 600f))
            repeat(16) { frame() }
            settle()
            assertEquals(84f, rail().first().boundsInRoot.width, 1f)
            state.reduced = true
            toggle("展开导航")
            repeat(4) { assertTrue(frame() in listOf(84f, 224f)) }
            assertEquals(224f, rail().first().boundsInRoot.width, 1f)
            state.reduced = false
            val settings = rail().single { it.config.getOrNull(SemanticsProperties.TestTag) == "profile-settings-button" }
            view.sendPointerEvent(PointerEventType.Press, settings.boundsInRoot.center)
            view.sendPointerEvent(PointerEventType.Release, settings.boundsInRoot.center)
            settle()
            state.queue = true
            state.pinned = true
            settle()
            assertTrue(view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" })
            state.navigateHistory(true)
            assertEquals(Tab.Home.name, state.stack.last())
            assertTrue(state.queue)
            state.pinned = false
            settle()
            state.navigateHistory(true)
            assertFalse(state.queue)
            state.navigateHistory(false)
            assertEquals("settings", state.stack.last())
        } finally { view.close() }
    }

    @Test
    fun expandingTheWindowKeepsPlayerDestinationsAndDismissesOnlyOneLayer() = java.awt.EventQueue.invokeAndWait {
        // Lazy layout callbacks use the AWT event thread even in an offscreen scene.
        // Drive resizing, gesture dispatch, measure and disposal on that same thread.
        val state = PlayerState(expanded = 1f).apply { reduced = true }
        val gesture = Gesture()
        var width by mutableIntStateOf(779)
        val view = scene(900, 900, gesture) {
            val window = LocalWindowInfo.current
            val sized = remember(window) { object : WindowInfo by window {
                override val containerSize get() = IntSize(width, 900)
                override val containerDpSize get() = DpSize(width.dp, 900.dp)
            } }
            CompositionLocalProvider(LocalMobileUi provides true, LocalWindowInfo provides sized) {
                Box(Modifier.width(width.dp)) { IeyApp(state, runClock = false) }
            }
        }
        var time = 0L
        fun settle() = repeat(12) { time += 80_000_000L; view.render(time).close() }
        fun sidebar() = view.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "listening-sidebar" }
        try {
            settle()
            val song = state.selectionVersion
            for (page in listOf(-1, 2)) {
                state.phonePage = page
                for (w in listOf(779, 780, 779, 840)) {
                    width = w
                    settle()
                    assertEquals(w >= 780, sidebar(), "page=$page width=$w")
                    assertEquals(page, state.phonePage)
                }
                gesture.start(); gesture.progress(.6f); gesture.cancel(); settle()
                assertTrue(sidebar())
                gesture.start(); gesture.finish(); settle()
                assertFalse(sidebar())
                assertEquals(if (page == 2) 1 else 0, state.phonePage)
                assertEquals(1f, state.expansionTarget)
                assertEquals(song, state.selectionVersion)
            }
        } finally { view.close() }
    }

    @Test
    fun playbackAndLyricsOutliveTheMainWindow() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        var starts = 0
        val audio = object : RequestedAudioController() {
            override fun setVolume(volume: Float) = Unit
            override suspend fun synchronize(player: PlayerState) {
                starts++
                selections.collect { if (it != null) player.syncPlayback(1200, true) }
            }
        }
        val state = PlayerState(audio = audio).apply {
            reduced = true
            play(songs.first(), songs)
        }
        var open by mutableStateOf(true)
        val view = scene(1040, 720, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) {
            PlayerEffects(state, runClock = false)
            if (open) PlayerContent(state, warmPlayer = false)
        }
        var time = 0L
        suspend fun settle() { repeat(10) { yield(); time += 33_333_333L; view.render(time).close() } }
        try {
            settle()
            open = false
            settle()
            state.skip(1)
            settle()
            assertEquals(songs[1].id, state.track?.id)
            assertEquals(1200L, state.positionMs)
            assertEquals(LocalIeyRepository.lyrics(songs[1].id), state.verses)
            open = true
            settle()
            assertEquals(1, starts)
            assertTrue(view.hasText(songs[1].name))
        } finally { view.close() }
    }

    @Test
    fun panesAlignAndKeepPlaybackAcrossTabs() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs()
        val rooms = Rooms(songs)
        val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
            override suspend fun messages(owner: ULong, section: String, peer: ULong, cursor: Long, message: String) =
                InboxPage(messages = listOf(Letter(Correspondent(17u, "听友"), "一起听歌吗？", 0, unread = 2)))
        }
        val state = PlayerState(repository = repo).apply {
            reduced = true
            libraryRequests.values.forEach { it() }
            play(songs.first(), songs)
        }
        val view = scene(1280, 838, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) { IeyApp(state, runClock = false) }
        var time = 0L
        suspend fun settle() { repeat(10) { yield(); time += 33_333_333L; view.render(time).close() } }
        fun bounds(tag: String) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }.boundsInRoot
        try {
            settle()
            val version = state.selectionVersion
            state.pinned = true
            for (pane in ListeningPane.entries) {
                state.showPane(pane)
                settle()
                val side = bounds("listening-sidebar")
                assertEquals(DesktopContentTop.value, side.top, 1f, pane.name)
                assertEquals(838f - DesktopContentEdge.value, side.bottom, 1f, pane.name)
                assertEquals(bounds("listening-main").right, side.left, 1f, pane.name)
                assertEquals(version, state.selectionVersion)
                if (pane == ListeningPane.Inbox) {
                    fun button(name: String) = view.nodes().single {
                        name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    }.boundsInRoot
                    for (pinned in listOf(false, true)) {
                        state.pinned = pinned
                        settle()
                        val listBounds = bounds("listening-sidebar")
                        assertTrue(view.hasText("消息"))
                        val pin = button(if (pinned) "取消固定" else "固定")
                        view.chooseItem("一起听歌吗？")
                        settle()
                        assertEquals(17uL, state.chatPeer?.id)
                        assertEquals(listBounds, bounds("listening-sidebar"))
                        val back = button("返回消息列表")
                        assertEquals(button("关闭侧栏").center.y, back.center.y, 1f)
                        assertTrue(back.bottom <= bounds("inbox").top)
                        assertFalse(view.hasText("消息"))
                        val contact = view.nodes().single {
                            it.config.getOrNull(SemanticsActions.OnClick)?.label == "查看个人主页"
                        }.boundsInRoot
                        assertEquals(back.center.y, contact.center.y, 1f)
                        assertTrue(contact.left >= back.right && contact.right <= pin.left)
                        view.sendPointerEvent(PointerEventType.Press, contact.center)
                        view.sendPointerEvent(PointerEventType.Release, contact.center)
                        settle()
                        assertEquals("user/17", state.stack.last())
                        assertEquals(pinned, state.pane == ListeningPane.Inbox)
                        state.pop()
                        settle()
                        assertEquals(17uL, state.chatPeer?.id)
                        view.tap("返回消息列表")
                        settle()
                        assertNull(state.chatPeer)
                        assertEquals(ListeningPane.Inbox, state.pane)
                        assertTrue(view.hasText("消息"))
                        assertTrue(view.hasText("一起听歌吗？"))
                    }
                }
            }
            state.openPlayer()
            state.showPane(ListeningPane.Room)
            settle()
            fun checkColumns() {
                val player = bounds("listening-main")
                val art = bounds("stage-art")
                val lyrics = bounds("lyric-stack")
                assertEquals(art.center.x, bounds("stage-title").center.x, 1f)
                assertTrue(lyrics.left - art.right >= 24f)
                val left = minOf(art.left, bounds("stage-artist").left)
                assertEquals(left - player.left, player.right - lyrics.right, 1f)
            }
            checkColumns()
            val lobby = bounds("room-lobby")
            val side = bounds("listening-sidebar")
            assertEquals(DesktopContentEdge.value, lobby.left - side.left, 1f)
            assertEquals(lobby.left - side.left, lobby.top - side.top, 1f)
            assertEquals(lobby.left - side.left, side.right - lobby.right, 1f)
            state.showPane(ListeningPane.Lyrics)
            settle()
            assertTrue(bounds("lyric-stack").left >= bounds("listening-sidebar").left)
            state.closePane()
            settle()
            checkColumns()
            state.expansionTarget = 0f
            state.pinned = false
            state.showPane(ListeningPane.Queue)
            settle()
            assertEquals(1280f, bounds("listening-main").right)
            assertEquals(1280f, bounds("listening-sidebar").right)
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
            override suspend fun songHearts(id: ULong): Long { loads++; yield(); return 12345 }
            override suspend fun songCommentCount(id: ULong) = 719L
        }
        val state = PlayerState(repository = repo).apply {
            reduced = true
            play(songs.first(), songs)
            openSearch()
            query = "歌"
            search.songs.loadMore()
        }
        List(2) { async { state.loadHearts(songs[1].id) } }.forEach { it.await() }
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
    fun commentHeaderStaysPutThroughPredictiveBackAndCancellation() {
        val gesture = Gesture()
        val root = SongComment(11u, "听友", "歌曲主评", 2, 1672099200000, null, replyCount = 1)
        val repo = object : IeyRepository by LocalIeyRepository {
            override suspend fun comments(id: ULong, latest: Boolean, page: Int, cursor: String) =
                CommentPage(listOf(root), 1, false, null)
            override suspend fun commentReplies(id: ULong, parent: ULong, afterMs: Long?) =
                CommentPage(listOf(root.copy(id = 12u, content = "楼中楼")), 1, false, null)
        }
        val song = runBlocking { repo.dailySongs().first().copy(name = "足够长的歌曲标题".repeat(8)) }
        val state = PlayerState(repository = repo).apply {
            play(song, listOf(song))
            openPlayer()
            showPane(ListeningPane.Comments)
        }
        val view = scene(390, 844, gesture) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun settle(n: Int = 24) = repeat(n) { time += 33_333_333L; view.render(time).close() }
        fun tag(name: String) = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        try {
            settle()
            val header = tag("comments-header").boundsInRoot
            val list = tag("comments-list").boundsInRoot
            val button = generateSequence(tag("open-replies-11")) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            settle(3)
            assertEquals(list, tag("comments-list").boundsInRoot)
            val opening = tag("replies-list").boundsInRoot
            assertTrue(opening.top > header.bottom)
            settle()
            assertTrue(tag("replies-list").boundsInRoot.top < opening.top)
            assertEquals(header, tag("comments-header").boundsInRoot)
            gesture.start()
            gesture.progress(.4f)
            settle(3)
            assertEquals(header, tag("comments-header").boundsInRoot)
            assertEquals(list, tag("comments-list").boundsInRoot)
            val preview = tag("replies-list").boundsInRoot
            assertTrue(preview.left > list.left && preview.right < list.right)
            assertEquals(list.center.x, preview.center.x, 1f)
            gesture.cancel()
            settle()
            assertTrue(view.hasText("楼中楼"))
            gesture.start()
            gesture.progress(.7f)
            gesture.finish()
            settle()
            assertEquals(header, tag("comments-header").boundsInRoot)
            assertFalse(view.hasText("楼中楼"))
            assertEquals(ListeningPane.Comments, state.pane)
        } finally { view.close() }
    }

    @Test
    fun repliesStayUnderTheirTargetAndKeepDrafts() {
        val parent = SongComment(11u, "林夏", "这首歌的前奏很好听。", 390, 1672099200000, null, replyCount = 1)
        val reply = SongComment(12u, "小舟", "我也喜欢这里的吉他。", 5, 1672531200000, null, authorId = 17u)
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
        val gesture = Gesture()
        val view = scene(390, 844, gesture) {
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
            click(tag("reply-11"))
            assertEquals("给主楼", tag("comment-editor")!!.config[SemanticsProperties.EditableText].text)
            click(tag("reply-12"))
            assertTrue(tag("comment-editor")!!.boundsInRoot.top >= tag("comment-content-12")!!.boundsInRoot.bottom)
            type("给小舟")
            click(view.nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == "查看个人主页" })
            assertEquals("user/17", state.stack.last())
            gesture.start(); gesture.finish()
            settle()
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

    private suspend fun expandedRoomPlayer(title: String): PlayerState {
        val songs = LocalIeyRepository.dailySongs()
        val rooms = Rooms(songs)
        val repository = object : IeyRepository by LocalIeyRepository, TogetherRepository by rooms {
            override suspend fun listener() = Listener(8u, "我", null)
        }
        val state = PlayerState(repository = repository, expanded = 1f).apply {
            libraryRequests.values.forEach { it() }
            reduced = true
            play(songs.first().copy(name = title, artists = listOf("ヨルシカ"),
                album = "だから僕は音楽を辞めた", albumId = 22u, artistRefs = listOf(ArtistRef(2u, "ヨルシカ"))), songs)
        }
        rooms.createRoom(8u)
        rooms.joinRoom(9u, "shared", 8u)
        checkNotNull(state.together).refresh()
        return state
    }

    @Test
    fun landscapeRoomUsesHeaderWithoutClippingTransport() = runBlocking<Unit> {
        val state = expandedRoomPlayer("五月は花緑青の窓辺から".repeat(3))
        for ((width, height) in listOf(805 to 332, 640 to 282, 568 to 300)) {
            val view = scene(width, height, Gesture()) {
                CompositionLocalProvider(LocalMobileUi provides true) {
                    IeyApp(state, runClock = false, playbackHosted = true)
                }
            }
            try {
                repeat(16) { view.render(it * 33_333_333L).close() }
                fun byTag(name: String) = view.nodes().single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == name
                }.boundsInRoot
                fun button(vararg names: String) = view.nodes().single { node ->
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it in names }
                }.boundsInRoot
                val room = byTag("room-entry")
                val more = button("更多播放操作")
                val transport = button("播放", "暂停")
                val handle = button("收起播放器")
                assertEquals(width / 2f, room.center.x, 1f)
                    assertTrue(handle.left >= room.left && handle.right < room.center.x && handle.center.y == room.center.y)
                assertTrue(room.right <= more.left && room.height == 48f, "$room / $more")
                assertTrue(room.bottom <= minOf(byTag("stage-title").top, byTag("stage-art").top))
                assertTrue(byTag("stage-artist").bottom <= button("播放进度").top + 1)
                assertTrue(transport.height >= 63f && transport.bottom <= height, "$width x $height $transport")
                assertTrue(button("上一首").height >= 55f && button("下一首").height >= 55f)
                view.sendPointerEvent(PointerEventType.Press, room.center)
                view.sendPointerEvent(PointerEventType.Release, room.center)
                assertEquals(ListeningPane.Room, state.pane)
                assertEquals(byTag("room-pill"), state.roomOrigin)
                state.closePane()
            } finally { view.close() }
        }
    }

    @Test
    fun largeRoomEntryFollowsToolModeAndAvoidsWindowButtons() = runBlocking<Unit> {
        val state = expandedRoomPlayer("五月は花緑青の窓辺から")
        state.playerTools = PlayerTool.entries
        for (platform in listOf("desktop", "windows", "tablet")) {
            val tablet = platform == "tablet"
            val width = if (platform == "windows") 780 else 1280
            val caption = if (platform == "windows") 138.dp else 0.dp
            val view = scene(width, 800, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) {
                CompositionLocalProvider(
                    LocalMobileUi provides tablet,
                    LocalWindowDragArea provides if (tablet) null else { _ -> },
                    LocalCaptionSize provides androidx.compose.ui.unit.DpSize(caption, 32.dp),
                ) { IeyApp(state, runClock = false, playbackHosted = true) }
            }
            var time = 0L
            try {
                for (minimal in listOf(false, true)) {
                    state.showPlayerTools = !minimal
                    repeat(12) { yield(); time += 33_333_333L; view.render(time).close() }
                    val room = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "room-entry" }.boundsInRoot
                    assertTrue(room.top in 0f..12f && room.height == 48f, "$platform $room")
                    val pill = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "room-pill" }.boundsInRoot
                    assertEquals(room.center.y, pill.center.y)
                    if (!minimal) {
                        val art = view.nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "stage-art" }.boundsInRoot
                        assertEquals(art.center.x, room.center.x, 1f, platform)
                        assertTrue(pill.bottom <= art.top)
                        if (platform == "desktop") assertTrue(room.left >= WindowControlsInset.value)
                    }
                    if (!tablet || minimal) {
                        val tools = view.nodes().single {
                            it.config.getOrNull(SemanticsProperties.TestTag) == "player-top-tools"
                        }.boundsInRoot
                        assertEquals(room.center.y, tools.center.y, 1f, platform)
                        assertTrue(tools.left >= room.right && tools.width >= 48f, "$platform $room $tools")
                        assertTrue(tools.right <= width - caption.value, "$platform $tools")
                    }
                    view.sendPointerEvent(PointerEventType.Press, room.center)
                    view.sendPointerEvent(PointerEventType.Release, room.center)
                    assertEquals(ListeningPane.Room, state.pane)
                    assertNull(state.roomOrigin)
                    state.closePane()
                }
            } finally { view.close() }
        }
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
            assertTrue(title.boundsInRoot.center.y in close.boundsInRoot.top..close.boundsInRoot.bottom)
            assertTrue(close.config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertFalse(session.visible)
            assertNotNull(session.room)
            session.open()
            settle()
            assertFalse(session.busy)
            view.tap("退出房间")
            settle()
            assertNotNull(session.room)
            view.chooseItem("退出")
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

    private object GuestRepository : IeyRepository by LocalIeyRepository, QrLoginRepository, TrackCollections {
        override suspend fun startQrLogin() = LoginQrCode("test", listOf(booleanArrayOf(true)))
        override suspend fun pollQrLogin() = LoginStatus.WaitingScan
        override suspend fun trackDetail(song: ULong) = error("unexpected track request")
        override suspend fun cloudTracks(owner: ULong) = error("guest cloud request")
        override suspend fun deleteCloudSong(owner: ULong, song: ULong) = error("guest cloud edit")
        override suspend fun matchCloudSong(owner: ULong, song: ULong, target: ULong) = error("guest cloud edit")
        override suspend fun similarTracks(song: ULong) = emptyList<TrackSummary>()
        override suspend fun userPlaylists() = emptyList<PlaylistSummary>()
        override suspend fun likedSongs() = LikedSongs(emptySet(), emptyList())
        override suspend fun playStats(): PlayStats? = null
    }

    @Test
    fun guestPagesOfferOneLoginAndDismissInPlace() = runBlocking<Unit> {
        val pages = mapOf(
            "settings" to "设置", "stats" to "歌曲播放排行", "userplaylists" to "我的歌单",
            "saved-artists" to "收藏的歌手", "saved-albums" to "收藏的专辑",
            "liked" to "我喜欢的音乐", "heart/1/2" to "心动模式", "cloud" to "音乐云盘",
            "daily" to "推荐新歌",
        )
        for (width in listOf(1280, 390)) {
            val state = PlayerState(repository = GuestRepository).apply { reduced = true }
            val view = scene(width, 850, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) {
                CompositionLocalProvider(LocalMobileUi provides (width < 600)) { IeyApp(state, runClock = false) }
            }
            var time = 0L
            suspend fun settle() { repeat(7) { yield(); time += 200_000_000L; view.render(time).close() } }
            try {
                settle()
                view.chooseItem(if (width < 600) "登录同步" else "登录看每日推荐")
                assertTrue(state.loginVisible)
                state.dismissLogin()
                for ((route, title) in pages) {
                    state.open(route)
                    settle()
                    val texts = view.nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
                    assertTrue(title in texts, "$width $route")
                    val button = if (route == "daily") "登录看每日推荐" else "登录网易云音乐"
                    assertEquals(listOf(button), texts.filter { it.startsWith("登录") }, "$width $route")
                    val point = view.nodes().single { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == button }
                    }.boundsInRoot.center
                    view.sendPointerEvent(PointerEventType.Press, point)
                    view.sendPointerEvent(PointerEventType.Release, point)
                    settle()
                    assertTrue(state.loginVisible, "$width $route")
                    view.tap("关闭登录")
                    settle()
                    assertFalse(state.loginVisible, "$width $route")
                    assertEquals(route, state.stack.last())
                    state.pop()
                    settle()
                }
                state.open("recent")
                settle()
                assertFalse(view.hasText("登录网易云音乐"))
            } finally { view.close() }
        }
    }

    @Test
    fun landscapePhoneSearchUsesTheRailAndReturnsToTheSamePage() {
        val repo = object : IeyRepository by LocalIeyRepository, CompanionRepository by emptyCompanion {}
        for ((width, height) in listOf(780 to 354, 726 to 312, 960 to 432)) {
            val state = PlayerState(repository = repo).apply { reduced = width != 780; open("settings") }
            val view = scene(width, height, Gesture()) {
                CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
            }
            var time = 0L
            fun settle() = repeat(6) { time += 200_000_000L; view.render(time).close() }
            fun tag(name: String) = view.nodes().singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == name }
            try {
                settle()
                val page = assertNotNull(tag("content-canvas")).boundsInRoot
                val button = assertNotNull(tag("rail-search")).boundsInRoot
                assertEquals(DesktopContentEdge.value, page.top, 1f)
                assertTrue(button.right <= page.left)
                assertNull(tag("search-pill"))
                val rail = assertNotNull(tag("navigation-rail"))
                val shortcuts = rail.subtree().filter { SemanticsProperties.Selected in it.config }.sortedBy { it.boundsInRoot.top }
                assertEquals(listOf("搜索音乐", "首页", "发现", "我的", "歌单", "设置"),
                    shortcuts.map { it.config[SemanticsProperties.ContentDescription].single() })
                assertEquals(shortcuts.last(), shortcuts.single { it.config[SemanticsProperties.Selected] })
                val centers = shortcuts.map { it.boundsInRoot.center }
                centers.forEach { assertEquals(rail.boundsInRoot.center.x, it.x, 1f) }
                assertEquals(56f, button.width, 1f)
                assertEquals(button.width, button.height, 1f)
                assertEquals(16f, shortcuts[1].boundsInRoot.top - button.bottom, 1f)
                fun checkRail(label: String?) {
                    val nodes = assertNotNull(tag("navigation-rail")).subtree()
                    val items = nodes.filter { SemanticsProperties.Selected in it.config }.sortedBy { it.boundsInRoot.top }
                    assertEquals(centers, items.map { it.boundsInRoot.center })
                    // Material measures all labels and only places the active one after settling.
                    val labels = nodes.filter { it.layoutInfo.isPlaced }.flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text }
                    }
                    assertEquals(listOfNotNull(label), labels)
                }
                checkRail("设置")
                val steps = centers.drop(1).zipWithNext { a, b -> b.y - a.y }
                assertTrue(steps.min() >= 40f && steps.max() - steps.min() <= 1f)
                assertTrue(shortcuts.last().boundsInRoot.bottom <= height)
                view.sendPointerEvent(PointerEventType.Press, button.center)
                view.sendPointerEvent(PointerEventType.Release, button.center)
                settle()
                assertTrue(assertNotNull(tag("rail-search")).config[SemanticsProperties.Selected])
                checkRail(null)
                val field = view.nodes().single { SemanticsActions.SetText in it.config }
                assertTrue(field.config[SemanticsProperties.Focused])
                assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("落日")))
                settle()
                assertEquals("落日", state.query)
                view.tap("返回")
                settle()
                assertEquals("settings", state.stack.last())
                assertEquals(page, tag("content-canvas")?.boundsInRoot)
                assertNull(tag("search-pill"))
                checkRail("设置")
                view.tap("首页")
                settle()
                checkRail("首页")
                val inbox = view.nodes().single { "消息中心" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                assertTrue(inbox.boundsInRoot.center.x > page.center.x)
            } finally { view.close() }
        }
    }

    @Test
    fun guestCloudLoginClearsTheLandscapePlayer() {
        val state = PlayerState(repository = GuestRepository).apply { reduced = true; open("cloud") }
        val view = scene(780, 354, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        try {
            repeat(6) { view.render(it * 200_000_000L).close() }
            val text = view.nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "登录网易云音乐" }
            }
            val button = generateSequence(text) { it.parent }.first { SemanticsActions.OnClick in it.config }
            val point = button.boundsInRoot.bottomCenter - Offset(0f, 6f)
            view.sendPointerEvent(PointerEventType.Press, point)
            view.sendPointerEvent(PointerEventType.Release, point)
            assertTrue(state.loginVisible)
        } finally { view.close() }
    }

    @Test
    fun guestLibraryHasOneLoginAndKeepsLocalListeningAvailable() = runBlocking<Unit> {
        for (width in listOf(1280, 390)) {
            val phone = width < 600
            val state = PlayerState(root = Tab.Profile, repository = GuestRepository,
                deviceMusic = DeviceMusicSource { error("not imported") }).apply {
                reduced = true
                libraryRequests.getValue(Feed.Recent)()
            }
            val view = scene(width, 850, Gesture(), coroutineContext.minusKey(kotlinx.coroutines.Job)) {
                CompositionLocalProvider(LocalMobileUi provides phone) { IeyApp(state, runClock = false) }
            }
            suspend fun settle() { repeat(8) { yield(); view.render().close() } }
            try {
                settle()
                val prompts = view.nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                    .map { it.text }.filter { it.startsWith("登录") }
                assertEquals(listOf("登录网易云音乐"), prompts)
                assertTrue(view.hasText("最近播放"))
                assertTrue(view.hasText("本地音乐"))
                assertTrue(view.hasText("听歌统计"))
                assertFalse(view.hasText("我喜欢的音乐"))
                view.chooseItem("云盘")
                assertTrue(state.loginVisible)
                state.dismissLogin()
                view.chooseItem("登录网易云音乐")
                assertTrue(state.loginVisible)
                state.signedIn("听友")
                settle()
                assertFalse(view.hasText("登录网易云音乐"))
                assertTrue(view.hasText("我喜欢的音乐"))
                assertTrue(view.hasText("我的歌单"))
            } finally { view.close() }
        }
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
    fun inboxSwipesCanCancelMarkReadOrHideWithoutOpeningChat() {
        val repo = object : IeyRepository by LocalIeyRepository, CompanionRepository by emptyCompanion {
            override suspend fun listener() = Listener(8u, "我", null)
        }
        val contact = Letter(Correspondent(17u, "听友"), "周末一起听", 200, 2)
        val second = Letter(Correspondent(18u, "小鱼"), "好久不见", 180)
        val state = PlayerState(repository = repo).apply {
            runBlocking { libraryRequests.values.forEach { it() } }
            inbox.restore(emptyMap())
            inbox.fetched(InboxSection.Private, listOf(contact, second), false, false)
            showPane(ListeningPane.Inbox)
        }
        val view = scene(390, 844, Gesture()) { InboxContent(state, phone = true) }
        fun message(letter: Letter = contact) = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == letter.text }
        }.positionInRoot
        try {
            with(PlayerTouches(view)) {
                settle()
                val home = message()
                val start = Offset(291f, home.y)
                touch(PointerEventType.Press, start)
                for (x in 1..6) touch(PointerEventType.Move, start - Offset(x * 10f, 0f))
                val held = message().x
                assertTrue(held < home.x - 30f)
                touch(PointerEventType.Release, start - Offset(60f, 0f))
                assertEquals(held, message().x, 5f, "The first settling frame must continue the drag")
                settle()
                assertEquals(home.x, message().x, 1f)
                drag(start, Offset(-184f, 9f), Offset(-75f, 3f))
                settle()
                assertFalse(state.inbox.hidden(contact))
                val right = Offset(88f, home.y)
                drag(right, Offset(140f, 6f))
                settle()
                assertEquals(2, state.inbox.unread(contact))
                drag(right, Offset(168f, 9f))
                settle()
                assertEquals(0, state.inbox.unread(contact))
                assertEquals(home.x, message().x, 1f)
                assertNull(state.chatPeer)
                drag(right, Offset(180f, 0f))
                assertEquals(home.x, message().x, 1f, "An already read contact has no right action")
                for (reduced in listOf(false, true)) {
                    state.reduced = reduced
                    settle()
                    drag(start, Offset(-174f, -8f))
                    settle()
                    assertTrue(state.inbox.hidden(contact))
                    assertFalse(view.hasText(contact.text))
                    assertTrue(view.hasText(second.text))
                    state.inbox.unhide()
                    settle()
                    assertEquals(home.x, message().x, 1f)
                }
                state.reduced = false
                state.inbox.fetched(InboxSection.Private, List(15) { i ->
                    Letter(Correspondent((100 + i).toULong(), "听众$i"), "记录$i", 150L - i)
                }, older = true, more = false)
                settle()
                val original = message(second)
                drag(Offset(195f, original.y), Offset(-17f, -74f), holdFrames = 8)
                assertTrue(message(second).y < original.y - 30f)
                assertEquals(original.x, message(second).x, 1f)
                assertFalse(state.inbox.hasHidden)
                assertNull(state.chatPeer)
                view.chooseItem(second.text)
                settle()
                assertEquals(second.sender, state.chatPeer)
                view.tap("返回消息列表")
                settle()
                assertNull(state.chatPeer)
                assertTrue(view.hasText(second.text))
            }
        } finally { view.close() }
    }

    @Test
    fun queueRowsOwnHorizontalDragsAndCanDisarmBeforeRelease() {
        val songs = runBlocking { LocalIeyRepository.dailySongs().take(6) }
        val state = PlayerState(expanded = 1f).apply {
            play(songs.first(), songs)
            phonePage = -1
        }
        val view = scene(390, 844, Gesture()) {
            CompositionLocalProvider(LocalMobileUi provides true) { IeyApp(state, runClock = false) }
        }
        var time = 0L
        fun frame() { time += 16_666_667L; view.render(time).close() }
        fun settle() = repeat(36) { frame() }
        fun touch(type: PointerEventType, point: Offset) {
            view.sendPointerEvent(type, point, timeMillis = time / 1_000_000L, type = PointerType.Touch)
            frame()
        }
        val song = songs[3]
        fun row() = view.nodes().single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "queued-${song.id}"
        }.boundsInRoot
        fun swipe(vararg fractions: Float) {
            val bounds = row()
            val start = bounds.center + Offset(if (fractions.first() > 0) -76f else 76f, 0f)
            touch(PointerEventType.Press, start)
            var point = start
            for (fraction in fractions) {
                point = start + Offset(bounds.width * fraction, 8f)
                touch(PointerEventType.Move, point)
            }
            touch(PointerEventType.Release, point)
            settle()
            assertEquals(-1, state.phonePage)
            assertEquals(songs.first(), state.track)
        }
        try {
            settle()
            val initial = state.pendingRows.toList()
            val left = row().left
            swipe(-.24f)
            swipe(.51f, .14f)
            swipe(-.62f, -.22f)
            assertEquals(initial, state.pendingRows)
            assertEquals(left, row().left, 1f)
            swipe(.51f)
            assertEquals(song, state.nextInQueue.first())
            for (reduced in listOf(false, true)) {
                state.reduced = reduced
                swipe(-.53f)
                assertFalse(song in state.nextInQueue)
                assertNotNull(state.notice?.undo).invoke()
                settle()
                assertEquals(song, state.nextInQueue.first())
                assertEquals(left, row().left, 1f)
            }
        } finally { view.close() }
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

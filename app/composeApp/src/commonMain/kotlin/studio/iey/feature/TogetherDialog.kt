package studio.iey.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.*
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.DesktopContentEdge

@Composable
internal fun RoomChip(
    s: PlayerState,
    modifier: Modifier = Modifier,
    indicator: (@Composable () -> Unit)? = null,
) {
    val session = s.together ?: return
    val room = session.room ?: return
    val count = maxOf(1, session.multi?.count ?: room.members.size, session.members.size)
    val colors = MaterialTheme.colorScheme
    val phone = LocalMobileUi.current && !LocalSpaciousWindow.current
    val bottomEntry = phone && indicator == null
    val origin = remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val presses = remember { MutableInteractionSource() }
    // The hit target stays 48 dp tall. Start the reveal at the smaller painted surface.
    Box(modifier.height(48.dp).testTag("room-entry")
        .clickable(interactionSource = presses, indication = null, onClickLabel = "打开一起听") {
            session.open()
            if (phone && session.visible) s.roomOrigin = origin.value
        }, contentAlignment = Alignment.Center) {
        Row(Modifier.height(36.dp).testTag("room-pill")
            .then(if (phone) Modifier.onGloballyPositioned { origin.value = it.boundsInRoot() } else Modifier)
            .clip(RoundedCornerShape(50)).background(colors.secondaryContainer).indication(presses, ripple())
            .padding(start = if (indicator == null) 13.dp else 0.dp, end = if (bottomEntry) 9.dp else 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            indicator?.invoke()
            Symbol(Glyph.Together, Modifier.size(18.dp), colors.onSecondaryContainer)
            Label(if (count > 1) "$count 人一起听" else "等待好友", MaterialTheme.typography.labelMedium, color = colors.onSecondaryContainer)
            UnreadBadge(session.unread)
            if (bottomEntry) Symbol(Glyph.Down, Modifier.size(16.dp).rotate(180f), colors.onSecondaryContainer)
        }
    }
}

private enum class RoomTab { Chat, Queue, Activity }

private enum class RoomPage(val title: String) {
    Add("点歌"), Members("在线成员")
}

@Composable
internal fun RoomContent(s: PlayerState) {
    val session = s.together ?: return
    val owner = s.account?.id ?: return
    val room = session.room
    val scope = rememberCoroutineScope()
    val phone = LocalMobileUi.current && !LocalSpaciousWindow.current
    val event = rememberNavigationEventState(NavigationEventInfo.None)
    var page by remember(owner, room?.id, session.matching) {
        mutableStateOf<RoomPage?>(null)
    }
    var tab by rememberSaveable(room?.id) { mutableStateOf(RoomTab.Chat) }
    var leave by remember(room?.id) { mutableStateOf(false) }
    val activityScroll = key(room?.id) { rememberLazyListState() }
    val back = { page = null }
    val chatScroll = key(room?.id) { rememberLazyListState() }
    val queueScroll = key(room?.id) { rememberLazyListState() }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    NavigationBackHandler(event, isBackEnabled = LocalMobileUi.current && page != null && session.visible,
        onBackCompleted = back)
    LaunchedEffect(owner) {
        if (session.room == null && !session.matching) session.refresh()
    }
    val inChat = session.visible && room != null && page == null && tab == RoomTab.Chat
    DisposableEffect(inChat) {
        session.readingChat = inChat
        if (inChat) session.unread = 0
        onDispose { session.readingChat = false }
    }
    if (leave) {
        AlertDialog(onDismissRequest = { leave = false },
            title = { Text("退出一起听？") },
            text = { Text("收起面板可以继续一起听。退出后将离开当前房间。") },
            dismissButton = { TextButton({ leave = false }) { Text("取消") } },
            confirmButton = { Button({
                leave = false
                scope.launch { session.leave() }
            }, enabled = !session.busy) { Text("退出") } })
    }
    // A pinned pane has its toolbar outside the rounded surface.
    val inset = PaddingValues(
        start = DesktopContentEdge, end = DesktopContentEdge,
        top = if (LocalPaneDocked.current) DesktopContentEdge else 0.dp,
        bottom = if (phone) 0.dp else DesktopContentEdge,
    )
    Box(Modifier.fillMaxWidth().testTag("room")) {
        if (room == null) {
            Column(Modifier.fillMaxWidth().padding(inset)) {
                if (phone) RoomTitle("一起听", close = s::closePane)
                RoomError(session)
                if (session.matching) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        LoadingMark()
                        Text("正在匹配听友", Modifier.padding(16.dp))
                        OutlinedButton({ scope.launch { session.cancelMatch() } }) { Text("取消匹配") }
                    }
                } else RoomLobby(session, phone)
            }
        } else PaneStack(page, event.transitionState.backEvent?.progress, s.reduced, Modifier.fillMaxSize(), main = {
            holder.SaveableStateProvider("main") {
                Column(Modifier.fillMaxSize().padding(inset)) {
                    RoomHeader(s, session, phone, { page = RoomPage.Members }, { leave = true }) { page = RoomPage.Add }
                    RoomError(session)
                    LiveRoom(s, session, tab, { tab = it }, chatScroll, queueScroll, activityScroll) { page = RoomPage.Add }
                }
            }
        }) { current ->
            Column(Modifier.fillMaxSize().padding(inset)) {
                val close = if (phone) s::closePane else null
                if (current == RoomPage.Members) {
                    RoomTitle(current.title, back, close)
                    RoomMembers(s, session)
                } else RoomSongPicker(s, session, current.title, back, close)
            }
        }
        session.voteError?.let { error ->
            // The app snackbar sits behind a floating room. Keep failures visible
            // without pushing the playback or queue buttons down.
            LaunchedEffect(error) {
                delay(3500)
                session.clearVoteError()
            }
            Snackbar(Modifier.align(Alignment.BottomCenter).padding(12.dp)) { Text(error) }
        }
        if (session.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter))
    }
}

@Composable
private fun RoomTitle(title: String, back: (() -> Unit)? = null, close: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) Action(Glyph.Back, "返回一起听", back, ActionTone.Ghost, size = 48.dp)
        Label(title, MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (close != null) Action(Glyph.Close, "收起一起听", close, ActionTone.Ghost, size = 48.dp)
    }
}

@Composable
internal fun RoomError(session: TogetherSession) {
    session.message?.let {
        Label(it, MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            maxLines = 2, modifier = Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun RoomHeader(s: PlayerState, session: TogetherSession, phone: Boolean,
    members: () -> Unit, leave: () -> Unit, pick: () -> Unit) {
    val owner = s.account ?: return
    val room = session.room ?: return
    val multi = session.multi
    val count = maxOf(1, multi?.count ?: room.members.size, session.members.size)
    val share = LocalMusicLinks.current
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth >= 345.dp && LocalDensity.current.fontScale <= 1.1f
        val tight = maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(if (tight) 10.dp else 22.dp))
                .clickable(onClickLabel = "在线成员", onClick = members).testTag("room-members")
                .padding(start = if (tight) 4.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!tight) {
                    val people = session.members.ifEmpty { listOf(Correspondent(owner.id, owner.nickname, owner.avatarUrl)) }
                    Row(horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                        people.take(if (stack) 2 else 1).forEach {
                            Box(Modifier.background(cs.surfaceContainerLow, androidx.compose.foundation.shape.CircleShape).padding(2.dp)) {
                                PersonIcon(if (it.id == owner.id) it.copy(avatar = it.avatar ?: owner.avatarUrl) else it)
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Column {
                    Label("一起听", MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(cs.primary, androidx.compose.foundation.shape.CircleShape))
                        Spacer(Modifier.width(5.dp))
                        Label("$count 人在线", MaterialTheme.typography.labelMedium, muted = true)
                        Symbol(Glyph.Forward, Modifier.size(12.dp), cs.onSurfaceVariant)
                    }
                }
            }
            if (multi == null) Action(Glyph.Add, "点歌", { pick() }, ActionTone.Ghost, size = 48.dp, enabled = !session.busy)
            multi?.current?.let { RoomVoteButton(s, session, it, queue = false) }
            if (share != null) Action(share.icon, if (share.copy) "复制邀请" else "邀请好友", {
                share.invite(s, RoomInvitation(room.id, owner.id, multi != null).url())
            }, ActionTone.Ghost, size = 48.dp)
            Action(Glyph.Leave, "退出房间", leave, ActionTone.Ghost, size = 48.dp, enabled = !session.busy)
            if (phone) Action(Glyph.Down, "收起一起听", s::closePane, ActionTone.Ghost, size = 48.dp)
        }
    }
}

@Composable
private fun ColumnScope.LiveRoom(s: PlayerState, session: TogetherSession, tab: RoomTab,
    select: (RoomTab) -> Unit, chatScroll: LazyListState, queueScroll: LazyListState,
    activityScroll: LazyListState, pick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val multi = session.multi != null
    val queue = multi && tab == RoomTab.Queue
    val activity = multi && tab == RoomTab.Activity
    val messages = remember(session.messages, multi, activity) {
        if (!multi) session.messages else session.messages.filter { it.roomActivity == activity }
    }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val typing by remember(ime, density) { thresholdStateOf { ime.getBottom(density) > 0 } }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize()) {
            if (!typing && this@BoxWithConstraints.maxHeight > 310.dp && (LocalMobileUi.current && !LocalSpaciousWindow.current || s.expansionTarget == 0f))
                RoomPlaybackBar(s, session)
            if (multi && (queue || activity || !typing)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val chat = if (session.unread == 0) "聊天" else "聊天 ${session.unread}"
                    val next = if (session.waiting.isEmpty()) "队列" else "队列 ${session.waiting.size}"
                    ConnectedButtonGroup(listOf(chat, next, "动态"), tab.ordinal, Modifier.weight(1f), "room-tab") {
                        select(RoomTab.entries[it])
                    }
                    Action(Glyph.Add, "点歌", pick, ActionTone.Primary, size = 48.dp)
                }
            }
            if (multi && queue) {
                RoomSongList(s, session, Modifier.weight(1f), queueScroll)
            } else if (session.extended) {
                val problem = session.chatError
                if (problem != null && messages.isNotEmpty()) Label(problem, MaterialTheme.typography.bodySmall, muted = true)
                val older: (() -> Unit)? = if (session.moreMessages && !session.busy) ({
                    scope.launch { session.olderMessages() }; Unit
                }) else null
                if (messages.isEmpty()) {
                    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Symbol(if (activity) Glyph.History else Glyph.Comment, Modifier.size(32.dp),
                            MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        Label(problem ?: when {
                            activity -> "暂无房间动态"
                            (session.multi?.count ?: session.room?.members?.size ?: 0) <= 1 -> "邀请好友一起听歌吧"
                            else -> "聊聊正在听的歌吧"
                        }, muted = true)
                        if (!multi && problem != null) {
                            session.members.singleOrNull { it.id != s.account?.id }?.let { peer ->
                                FilledTonalButton({
                                    s.chatPeer = peer
                                    s.showPane(ListeningPane.Inbox)
                                }, Modifier.padding(top = 12.dp)) { Label("给${peer.name}发私信") }
                            }
                        }
                        if (older != null) TextButton(older) { Text("加载更早消息") }
                    }
                } else ChatList(s, messages, Modifier.weight(1f).fillMaxWidth(), older,
                    list = if (activity) activityScroll else chatScroll, room = true)
            } else RoomMembers(s, session)
        }
    }
    // Keep the text input in the same layout node while the IME changes the height of the feed.
    if (session.extended && !queue && !activity && (multi || session.pairChat != null)) {
        Composer(session.draft, { session.draft = it }, session.busy || !session.canChat, if (multi) 100 else 20) {
            scope.launch { session.sendChat() }
        }
    }
}

@Composable
private fun RoomPlaybackBar(s: PlayerState, session: TogetherSession) {
    val song = s.track ?: return
    val multi = session.multi
    val colors = MaterialTheme.colorScheme
    val cues = rememberLyricCues(s, false)
    val cue by remember(cues) { derivedStateOf { cues?.getOrNull(cues.cueAt(s.positionMs) { it.line.startMs }) } }
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp),
        color = colors.surfaceContainerHigh, shape = RoundedCornerShape(22.dp)) {
        Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Artwork(song.sleeve, Modifier.size(52.dp), radius = 14.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Label(song.name, MaterialTheme.typography.titleSmall)
                Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                if (!cues.isNullOrEmpty()) Label(cue?.line?.text.orEmpty(), MaterialTheme.typography.bodySmall,
                    color = colors.primary)
            }
            Action(if (s.transportPlaying) Glyph.Pause else Glyph.Play, if (s.transportPlaying) "暂停" else "播放",
                s::togglePlayback, ActionTone.Primary, size = 48.dp)
            if (multi == null || multi.current != null) {
                Action(Glyph.Next, if (multi == null) "下一首" else "请求切歌", { s.skip(1) },
                    ActionTone.Ghost, size = 48.dp)
            }
        }
    }
}

@Composable
private fun RoomLobby(session: TogetherSession, phone: Boolean) {
    val scope = rememberCoroutineScope()
    var public by rememberSaveable { mutableStateOf(false) }
    val ready = !session.busy
    val online = session.currentSongId != null
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(top = if (LocalPaneDocked.current) 0.dp else 4.dp, bottom = if (phone) 14.dp else 0.dp)
        .testTag("room-lobby"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (session.extended) {
                LobbyAction(Glyph.Groups, "创建多人房间", first = true, enabled = ready && online,
                    action = { scope.launch { session.createMulti(public) } }) {
                    Row(Modifier.clip(RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp))
                        .toggleable(public, enabled = ready && online, role = Role.Switch) { public = it }
                        .semantics { contentDescription = "允许陌生人匹配加入" }.heightIn(min = 56.dp)
                        .padding(start = 6.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Label("公开", MaterialTheme.typography.labelMedium, muted = true)
                        Switch(public, onCheckedChange = null, enabled = ready && online)
                    }
                }
            }
            LobbyAction(Glyph.PairListen, "创建双人房间", first = !session.extended,
                enabled = ready, action = { scope.launch { session.enter(null) } })
            if (session.extended) {
                LobbyAction(Glyph.Shuffle, "匹配听友", first = false, enabled = ready && online,
                    action = { scope.launch { session.match() } })
            }
            JoinRoom(session)
        }
        if (session.extended && !online) Label("多人建房和匹配需要先播放一首在线歌曲", muted = true, maxLines = 2)
    }
}

@Composable
private fun LobbyAction(icon: Glyph, title: String, first: Boolean, enabled: Boolean,
    action: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val target = if (trailing == null) Modifier else Modifier.clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp))
    LobbyRow(icon, target.clickable(enabled = enabled, role = Role.Button, onClick = action),
        first = first, enabled = enabled, trailing = trailing) {
        Label(title, MaterialTheme.typography.titleMedium, maxLines = 2)
    }
}

@Composable
private fun LobbyRow(icon: Glyph, modifier: Modifier = Modifier, first: Boolean = false, last: Boolean = false,
    enabled: Boolean = true, focused: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f)
    Surface(shape = groupedRowShape(first, last), contentColor = ink,
        color = if (focused) colors.surfaceContainerHigh else colors.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).then(modifier).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(icon, Modifier.size(22.dp), color = if (enabled) colors.primary else ink)
                Box(Modifier.weight(1f).heightIn(min = 56.dp).padding(vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart) { content() }
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun JoinRoom(session: TogetherSession) {
    val scope = rememberCoroutineScope()
    val input = key(session.invitation) { rememberTextFieldState(session.invitation?.url().orEmpty()) }
    val link = input.text.toString()
    val invitation = remember(link) { RoomInvitation.parse(link) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val invalid = link.isNotBlank() && invitation == null
    fun join() {
        if (invitation == null || session.busy) return
        focus.clearFocus()
        scope.launch { session.enter(invitation) }
    }
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val invalidLink = "没有识别到网易云一起听邀请链接"
    BasicTextField(input, Modifier.fillMaxWidth().editingPlaybackText()
        .onFocusChanged { focused = it.isFocused }.testTag("room-invite")
        .semantics { if (invalid) error(invalidLink) },
        lineLimits = TextFieldLineLimits.SingleLine,
        inputTransformation = InputTransformation { if (length > 4096) replace(4096, length, "") },
        textStyle = MaterialTheme.typography.titleMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        onKeyboardAction = { join() },
        decorator = { field ->
            LobbyRow(Glyph.Link, last = true, focused = focused, trailing = {
                if (invitation != null) {
                    Button(::join, Modifier.padding(horizontal = 8.dp), enabled = !session.busy) { Text("加入") }
                } else if (link.isNotEmpty()) {
                    Action(Glyph.Close, "清空邀请链接", { input.clearText() }, ActionTone.Ghost, size = 48.dp)
                }
            }) {
                if (link.isEmpty()) Label("粘贴链接加入", MaterialTheme.typography.titleMedium, muted = focused)
                field()
            }
        })
    if (invalid) Label(invalidLink, MaterialTheme.typography.bodySmall, color = colors.error)
}

@Composable
private fun RoomMembers(s: PlayerState, session: TogetherSession) {
    val owner = s.account ?: return
    LaunchedEffect(session.multi?.id, session.visible) { if (session.visible) session.watchMembers() }
    val people = session.members
    val docked = LocalPaneDocked.current
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(vertical = 10.dp)) {
        if (people.isEmpty()) items(session.room?.members.orEmpty()) {
            ListItem(headlineContent = { Text(it) }, leadingContent = { Symbol(Glyph.Profile) })
        }
        itemsIndexed(people, key = { _, person -> person.id.toString() }) { index, person ->
            val mine = person.id == owner.id
            Row(Modifier.fillMaxWidth().clip(groupedRowShape(index == 0, index == people.lastIndex))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable { s.openPerson(person, docked) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PersonIcon(if (mine) person.copy(avatar = person.avatar ?: owner.avatarUrl) else person)
                Label(person.name, MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (mine) Label("我", MaterialTheme.typography.labelMedium, muted = true)
                Symbol(Glyph.Forward, Modifier.size(18.dp))
            }
        }
        val missing = (session.multi?.count ?: 0) - people.size
        if (missing > 0) item {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                Label("还有 ${missing} 位听友的信息正在同步", MaterialTheme.typography.bodyMedium, muted = true)
            }
        }
    }
}

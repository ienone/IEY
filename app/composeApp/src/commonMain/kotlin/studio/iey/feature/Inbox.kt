package studio.iey.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import kotlin.time.TimeSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.LocalVisualActivity

@Composable
internal fun ObserveInbox(s: PlayerState) {
    val source = s.repository as? CompanionRepository ?: return
    val owner = s.account?.id ?: return
    val inbox = s.inbox
    LaunchedEffect(owner, inbox) {
        if (!inbox.ready) inbox.restore(optional { s.inboxStore?.readReceipts(owner) }.orEmpty())
        snapshotFlow { inbox.marks }.collect { marks ->
            optional { s.inboxStore?.saveReceipts(owner, marks) }
        }
    }
    if (!LocalVisualActivity.current || !inbox.ready) return
    val open = s.pane == ListeningPane.Inbox
    if (open && inbox.counts.isNotEmpty()) return
    LaunchedEffect(owner, inbox, open) {
        while (isActive) {
            val counts = optional { source.messages(owner, "counts").unreadCounts() }.orEmpty()
            val verifyContacts = InboxSection.Private !in counts ||
                (inbox.hasReceipts && (counts[InboxSection.Private] ?: 0) > 0)
            inbox.updateCounts(if (verifyContacts) counts - InboxSection.Private else counts)
            if (verifyContacts && !open) optional { source.messages(owner, "private") }?.let { data ->
                val contacts = data.rows("msgs").map { it.letter(owner, true) }
                inbox.fetched(InboxSection.Private, contacts, false,
                    data.text("more", "hasMore")?.toBoolean() ?: (contacts.size >= 30))
            }
            if (open) break
            delay(90000)
        }
    }
}

@Composable
internal fun InboxButton(s: PlayerState, modifier: Modifier = Modifier) {
    val origin = remember { mutableStateOf<Offset?>(null) }
    Box(modifier.size(48.dp).onGloballyPositioned { origin.value = it.boundsInRoot().center }) {
        Action(Glyph.Comment, "消息中心", {
            s.inboxOrigin = origin.value
            s.showPane(ListeningPane.Inbox)
        }, ActionTone.Ghost, size = 48.dp)
        UnreadBadge(s.messageCount, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
internal fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    if (count > 0) Badge(modifier.clearAndSetSemantics { contentDescription = "$count 条未读消息" }) {
        Text(if (count > 99) "99+" else count.toString())
    }
}

@Composable
internal fun PersonIcon(person: Correspondent) {
    if (!person.avatar.isNullOrBlank()) Artwork(Sleeve(person.id, person.avatar), Modifier.size(36.dp), shape = CircleShape, cropArtistMatte = true)
    else Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center) {
        Text(person.name.take(1), color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
internal fun Composer(value: String, change: (String) -> Unit, busy: Boolean, limit: Int, send: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val field = if (editing.text == value) editing else TextFieldValue(value, TextRange(value.length))
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val event = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(event, isBackEnabled = expanded, onBackCompleted = { expanded = false })
    // This panel lives below the field in the same window. A popup takes IME focus on Android.
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Action(if (expanded) Glyph.Down else Glyph.Mood, if (expanded) "收起表情" else "表情",
                { expanded = !expanded }, ActionTone.Ghost, size = 48.dp, filled = false)
            TextField(field, { next ->
                if (next.text.length <= limit || next.text.length < value.length) {
                    editing = next
                    if (value != next.text) change(next.text)
                }
            }, modifier = Modifier.weight(1f).editingPlaybackText().testTag("chat-draft"),
                maxLines = if (expanded && typing) 2 else 4, placeholder = { Text("说点什么…", maxLines = 1) },
                shape = RoundedCornerShape(24.dp), colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
            Spacer(Modifier.width(6.dp))
            FilledTonalButton(send, contentPadding = PaddingValues(horizontal = 12.dp),
                enabled = !busy && value.isNotBlank()) { Text("发送") }
        }
        androidx.compose.animation.AnimatedVisibility(expanded) {
            LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.fillMaxWidth()
                .height(if (typing) 104.dp else 200.dp).testTag("chat-emoticons")
                .clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
                contentPadding = PaddingValues(4.dp)) {
                val entries = emoticons.entries.toList()
                items(entries.size) { i ->
                    val (name, symbol) = entries[i]
                    QuietIconButton({
                        val insert = "[$name]"
                        val range = field.selection
                        val text = value.replaceRange(range.min, range.max, insert)
                        if (text.length <= limit) {
                            editing = TextFieldValue(text, TextRange(range.min + insert.length))
                            change(text)
                        }
                    }, Modifier.size(48.dp).testTag("insert-emoticon-$name"), enabled = !busy) {
                        Text(symbol, fontSize = 24.sp, lineHeight = 30.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatList(s: PlayerState, letters: List<Letter>, modifier: Modifier, older: (() -> Unit)? = null,
    list: LazyListState = rememberLazyListState(), room: Boolean = false) {
    val docked = LocalPaneDocked.current
    var latest by remember(list) { mutableStateOf(letters.lastOrNull()) }
    LaunchedEffect(letters.lastOrNull()) {
        val incoming = letters.lastOrNull()
        if (incoming != latest && (list.firstVisibleItemIndex == 0 || incoming?.sender?.id == s.account?.id))
            list.scrollToItem(0)
        latest = incoming
    }
    LazyColumn(modifier, state = list, reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(12.dp, if (room) Alignment.Top else Alignment.Bottom),
        contentPadding = PaddingValues(vertical = 12.dp)) {
        items(letters.asReversed(), key = if (room) Letter::roomKey else null) { message ->
            if (room && (message.songId != null || message.sender == null)) {
                RoomActivity(s, message)
                return@items
            }
            val mine = message.sender?.id == s.account?.id
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                if (!mine) message.sender?.let { person ->
                    Box(Modifier.clip(CircleShape).clickable { s.openPerson(person, docked) }) { PersonIcon(person) }
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.fillMaxWidth(.86f), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    if (!mine) message.sender?.let { Text(it.name, style = MaterialTheme.typography.labelMedium) }
                    MessageBody(s, message, mine)
                }
            }
        }
        if (older != null) item { TextButton(older) { Text("加载更早消息") } }
    }
}

@Composable
private fun MessageBody(s: PlayerState, letter: Letter, mine: Boolean) {
    val docked = LocalPaneDocked.current
    val link = letter.link ?: letter.text
    val invite = remember(link) { RoomInvitation.parse(link) }
    val music = remember(link) { sharedMusic(link) }
    val cs = MaterialTheme.colorScheme
    val card = letter.shared
    if ((invite != null && s.together != null) || music != null) {
        val kind = music?.kind?.label ?: "一起听"
        val title = card?.title?.takeIf(String::isNotBlank)
            ?: if (invite != null) "邀请你一起听" else "查看$kind"
        val comment = letter.text.takeUnless { it == title || it == link || it.startsWith("分享$kind") && title in it }
        val icon = when (music?.kind) {
            MusicLinkKind.Album -> Glyph.Cover
            MusicLinkKind.Playlist -> Glyph.Playlist
            MusicLinkKind.Artist -> Glyph.Profile
            MusicLinkKind.Song -> Glyph.Play
            null -> Glyph.Together
        }
        Surface(onClick = {
            if (invite != null && s.together != null) {
                s.together.invitation = invite
                s.together.open()
            } else if (music != null) s.openFromListening(music.route, docked)
        }, modifier = Modifier.fillMaxWidth().testTag("message-resource"), shape = RoundedCornerShape(20.dp),
            color = if (mine) cs.primaryContainer else cs.surfaceContainerHigh) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!comment.isNullOrBlank()) CommentBody(comment)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (music != null && card?.image != null) Artwork(Sleeve(music.id, card.image), Modifier.size(56.dp),
                        shape = if (music.kind == MusicLinkKind.Artist) CircleShape else RoundedCornerShape(13.dp))
                    else Box(Modifier.size(52.dp).background(cs.secondaryContainer, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center) { Symbol(icon, color = cs.onSecondaryContainer) }
                    Column(Modifier.weight(1f)) {
                        Label(kind, MaterialTheme.typography.labelSmall, muted = true)
                        Label(title, MaterialTheme.typography.titleSmall, maxLines = 2)
                        card?.caption?.let { Label(it, MaterialTheme.typography.bodySmall, muted = true) }
                    }
                    Symbol(Glyph.Forward, Modifier.size(16.dp))
                }
            }
        }
        return
    }
    Surface(shape = RoundedCornerShape(18.dp), color = if (mine) cs.primaryContainer else cs.surfaceContainerHigh) {
        CommentBody(letter.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

@Composable
internal fun InboxHeader(s: PlayerState, peer: Correspondent?, docked: Boolean) {
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (peer == null) {
            Text("消息", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
            return@Row
        }
        Action(Glyph.Back, "返回消息列表", { s.chatPeer = null }, ActionTone.Ghost, size = 48.dp)
        Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = "查看个人主页") { s.openPerson(peer, docked) },
            verticalAlignment = Alignment.CenterVertically) {
            PersonIcon(peer)
            Spacer(Modifier.width(12.dp))
            Label(peer.name, MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Symbol(Glyph.Forward, Modifier.size(16.dp))
            Spacer(Modifier.width(12.dp))
        }
    }
}

@Composable
internal fun InboxContent(s: PlayerState, phone: Boolean, back: Float? = null) {
    val api = s.repository as? CompanionRepository ?: return
    val owner = s.account?.id ?: return
    val inbox = s.inbox
    if (!inbox.ready) return
    var section by rememberSaveable { mutableIntStateOf(0) }
    val tab = InboxSection.entries[section]
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val reveal = remember(owner) { RowReveal() }
    PaneStack(s.chatPeer, back, s.reduced, Modifier.fillMaxSize().testTag("inbox"), reveal, main = {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                if (phone) Action(Glyph.Back, "返回", s::closePane, ActionTone.Ghost, size = 48.dp)
                Label(if (phone) "消息" else if (s.messageCount > 0) "${s.messageCount} 条未读" else "已全部读完",
                    if (phone) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f))
                if (inbox.hasHidden) TextButton(inbox::unhide) { Text("取消隐藏") }
                FilledTonalButton({ inbox.readAll() }, enabled = s.messageCount > 0) { Text("全部已读") }
            }
            ConnectedButtonGroup(InboxSection.entries.map {
                if ((inbox.counts[it] ?: 0) > 0) "${it.label} •" else it.label
            }, section, Modifier.fillMaxWidth().padding(vertical = 10.dp), "inbox-tabs") { section = it }
            holder.SaveableStateProvider(tab.name) {
                MessageList(s, api, owner, tab, null, reveal)
            }
        }
    }) { peer ->
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            if (phone) InboxHeader(s, peer, docked = false)
            holder.SaveableStateProvider("chat/${peer.id}") {
                MessageList(s, api, owner, tab, peer)
            }
        }
    }
}

@Composable
private fun ColumnScope.MessageList(s: PlayerState, api: CompanionRepository, owner: ULong,
    tab: InboxSection, peer: Correspondent?, reveal: RowReveal? = null) {
    val inbox = s.inbox
    val docked = LocalPaneDocked.current
    val direct = peer != null
    val contacts = !direct && tab == InboxSection.Private
    val scope = rememberCoroutineScope()
    val page = remember(inbox, tab, peer) { inbox.page(peer?.let { "chat/${it.id}" } ?: tab.name) }
    var draft by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(page.freshForMs <= 0) }
    var sending by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var older by remember { mutableStateOf(false) }
    val active = LocalVisualActivity.current && s.pane == ListeningPane.Inbox && s.chatPeer == peer
    LaunchedEffect(refresh, owner, active) {
        if (!active) return@LaunchedEffect
        if (refresh == 0 && !direct && page.freshForMs > 0) {
            loading = false
            if (!contacts) {
                inbox.readTab(tab)
                return@LaunchedEffect
            }
            delay(page.freshForMs)
        }
        do {
            val old = page.letters
            val cursor = when {
                !older -> -1L
                direct -> old.firstOrNull()?.time ?: 0L
                contacts || tab == InboxSection.Mentions -> old.size.toLong()
                else -> old.lastOrNull()?.time ?: -1L
            }
            val data = optional { api.messages(owner, if (direct) "history" else tab.method, peer?.id ?: 0uL, cursor) }
            if (data == null) error = "加载失败，点此重试"
            else {
                val incoming = data.rows(if (direct) "msgs" else tab.field).map { it.letter(owner, contacts) }
                val more = incoming.isNotEmpty() && (data.text("more", "hasMore")?.toBoolean() ?: (incoming.size >= 30))
                if (peer != null) {
                    page.letters = (old + incoming).distinctBy { Triple(it.sender?.id, it.time, it.messageId ?: it.text + it.link.orEmpty()) }.sortedBy { it.time }
                    if (older || old.isEmpty()) page.more = more
                    page.fetched = TimeSource.Monotonic.markNow()
                    if (!older) page.letters.lastOrNull()?.let { inbox.readConversation(peer, it) }
                } else inbox.fetched(tab, incoming, older, more)
                if (error?.startsWith("加载") == true) error = null
            }
            loading = false
            older = false
            when {
                direct -> delay(4500)
                contacts -> delay(InboxRefreshMs)
                else -> break
            }
        } while (isActive)
    }
    val letters = if (contacts) page.letters.filterNot(inbox::hidden) else page.letters
    if (loading && letters.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { reason -> TextButton({ error = null; refresh++ }) { Text(reason) } }
    val loadMore = if (!page.more || loading) null else ({
        loading = true
        older = true
        refresh++
        Unit
    })
    if (peer != null) {
        ChatList(s, letters, Modifier.weight(1f).fillMaxWidth(), loadMore)
        Composer(draft, { draft = it }, sending, 500) {
            val text = draft.trim()
            if (!sending && text.isNotBlank()) {
                sending = true
                scope.launch {
                    val result = optional { api.messages(owner, "send", peer.id, message = text) }
                    if (result == null) error = "发送失败，草稿已保留"
                    else {
                        if (draft.trim() == text) draft = ""
                        error = null
                        inbox.page(InboxSection.Private.name).fetched = null
                        refresh++
                    }
                    sending = false
                }
            }
        }
    } else {
        if (!loading && letters.isEmpty() && error == null) Surface(Modifier.fillMaxWidth(),
            shape = groupedRowShape(true, true), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Symbol(Glyph.Comment, Modifier.size(36.dp))
                Spacer(Modifier.height(12.dp))
                Label("暂无${tab.label}", MaterialTheme.typography.titleMedium)
            }
        }
        val wheelAxis = remember(page) { RowWheelAxis() }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (contacts) 2.dp else 8.dp)) {
            itemsIndexed(letters, key = { i, item -> if (contacts) item.sender?.id?.toString() ?: "other/$i" else i }) { i, letter ->
                val person = letter.sender
                val unread = if (contacts) inbox.unread(letter) else 0
                val shape = groupedRowShape(!contacts || i == 0, !contacts || i == letters.lastIndex)
                val cs = MaterialTheme.colorScheme
                val row = if (contacts) remember { ListRowBounds() } else null
                val motion = if (contacts && !s.reduced) Modifier.animateItem() else Modifier
                RowSwipe(wheelAxis, contacts && person != null, shape, s.reduced,
                    towardStart = SwipeAction.Hide, towardEnd = SwipeAction.Read.takeIf { unread > 0 },
                    modifier = motion.then(row?.modifier ?: Modifier), onAction = { action ->
                        if (person != null) inbox.readContact(person.id, letter.time, hide = action == SwipeAction.Hide)
                    }) {
                    Row(Modifier.fillMaxWidth().clip(shape).background(if (unread > 0) cs.secondaryContainer else cs.surfaceContainer)
                        .clickable(enabled = contacts && person != null) {
                            reveal?.capture(row?.coordinates)
                            s.chatPeer = person
                        }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = if (contacts) Alignment.CenterVertically else Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (person != null) Box(Modifier.clip(CircleShape).clickable { s.openPerson(person, docked) }) {
                            PersonIcon(person)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Label(person?.name ?: tab.label, MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                if (letter.time > 0) Label(Instant.fromEpochMilliseconds(letter.time)
                                    .toLocalDateTime(TimeZone.currentSystemDefault()).date.toString(), MaterialTheme.typography.labelSmall, muted = true)
                                if (unread > 0) Badge { Text(unread.toString()) }
                            }
                            if (contacts) Text(letter.shared?.let { "分享了《${it.title}》" } ?: letter.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                            else MessageBody(s, letter, false)
                        }
                    }
                }
            }
            if (loadMore != null) item { TextButton(loadMore) { Text("加载更多") } }
        }
    }
}

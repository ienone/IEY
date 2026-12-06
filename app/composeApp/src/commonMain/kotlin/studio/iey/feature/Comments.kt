@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.rememberNavigationEventState
import studio.iey.navigation.backEvent
import studio.iey.navigation.PanelMotion
import studio.iey.navigation.slidePanel
import studio.iey.navigation.panelVisibility
import studio.iey.navigation.RouteTravelMillis
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.theme.BackgroundStyle
import studio.iey.theme.SurfaceTheme
import studio.iey.theme.paletteScheme
import studio.iey.theme.playbackScheme
import studio.iey.theme.DesktopContentTop
import studio.iey.theme.DesktopContentEdge
import studio.iey.theme.ContentCornerRadius
import studio.iey.navigation.PlayerState
import studio.iey.navigation.DistinctRows
import studio.iey.navigation.request

internal fun listeningPanelShape(compact: Boolean) = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)

@Composable
internal fun ListeningWorkspace(s: PlayerState, canvas: @Composable BoxWithConstraintsScope.(queueDocked: Boolean, commentsDocked: Boolean, togglePin: (() -> Unit)?) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val mobile = LocalMobileUi.current
        val current = s.commentsTrack
        // A pin belongs to this open panel. Closing it must not dock the next one.
        var queuePinned by remember(s.queue) { mutableStateOf(false) }
        var commentsPinned by remember(current != null) { mutableStateOf(false) }
        var lyrics by remember(s.queue) { mutableStateOf(false) }
        val canPin = maxWidth >= 1120.dp && (!mobile || LocalSpaciousWindow.current)
        val dockQueue = canPin && queuePinned && s.queue
        val dockComments = canPin && commentsPinned && current != null
        val docked = dockQueue || dockComments
        val width = (maxWidth * .30f).coerceIn(352.dp, 456.dp)
        val toggle: (() -> Unit)? = if (canPin) ({
            if (dockComments) s.commentsTrack = null
            queuePinned = !dockQueue
        }) else null
        BoxWithConstraints(Modifier.fillMaxSize().padding(end = if (docked) width else 0.dp).testTag("listening-main")) {
            canvas(dockQueue, dockComments, toggle)
        }
        val side = Modifier.align(Alignment.CenterEnd).width(width).fillMaxHeight().safeDrawingPadding()
        if (dockQueue && !dockComments) {
            val panel = side.padding(top = DesktopContentTop, end = DesktopContentEdge, bottom = DesktopContentEdge)
                .clip(RoundedCornerShape(ContentCornerRadius)).testTag("listening-sidebar")
            studio.iey.theme.PlaybackTheme { palette ->
                val cs = MaterialTheme.colorScheme
                Box(panel.background(cs.surface)) {
                    studio.iey.theme.AmbientFlowBackground(palette, s.dark, s.style,
                        s.reduced, true, lyrics && s.playing, Modifier.matchParentSize())
                    Column(Modifier.fillMaxSize().background(cs.surfaceContainer.copy(alpha = .58f))) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("队列", "歌词").forEachIndexed { index, title ->
                                val selected = lyrics == (index == 1)
                                Tab(selected, { lyrics = index == 1 }, Modifier.weight(1f).clip(CircleShape)
                                    .background(if (selected) cs.primary.copy(alpha = .16f) else androidx.compose.ui.graphics.Color.Transparent),
                                    text = { Text(title) }, selectedContentColor = cs.primary, unselectedContentColor = cs.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(8.dp))
                            PinAction(true) { queuePinned = false; lyrics = false }
                            Action(Glyph.Close, "关闭侧栏", { s.queue = false }, ActionTone.Ghost, size = 48.dp)
                        }
                        if (lyrics) {
                            if (s.track != null) Lyrics(s, compact = true, pinned = true)
                        } else QueuePanel(s, false, Modifier.weight(1f), toggle, pinned = true)
                    }
                }
            }
        }
        var retained by remember { mutableStateOf<TrackSummary?>(null) }
        val song = current ?: retained
        var thread by remember(song?.id) { mutableStateOf<SongComment?>(null) }
        val close = { s.commentsTrack = null }
        val back = { if (thread != null) thread = null else close() }
        val event = rememberNavigationEventState(NavigationEventInfo.None)
        NavigationBackHandler(event, isBackEnabled = mobile && current != null && !(dockComments && s.queue), onBackCompleted = back)
        val drag = event.transitionState.backEvent
        val reveal = key(dockComments) { panelVisibility(current != null && !dockComments, drag.takeIf { thread == null }) }
        if (current != null || !reveal.visible) SideEffect { retained = current }
        if (song != null && (current != null || reveal.visible)) key(song.id) {
            // Comments can be opened from a list and stay open across track changes.
            val colors = if (song.id == s.track?.id || s.style == BackgroundStyle.PureTheme) playbackScheme
                else paletteScheme(s.artworkPalette(song.sleeve), s.dark)
            SurfaceTheme(colors) {
                EditableComments(s, song.id) {
                    SongCommentReader(song, s, reveal, thread, drag, { thread = it }, back, close, if (dockComments) side else null,
                        if (canPin) ({
                            if (dockQueue) s.queue = false
                            commentsPinned = !commentsPinned
                        }) else null)
                }
            }
        }
    }
}

@Composable
private fun SongCommentReader(song: TrackSummary, s: PlayerState, reveal: PanelMotion, thread: SongComment?,
    drag: NavigationEvent?, select: (SongComment?) -> Unit, back: () -> Unit, close: () -> Unit, dock: Modifier?, toggle: (() -> Unit)?) {
    val actions = LocalCommentActions.current
    val editing = actions?.editor != null
    val dismiss = { if (actions?.editor != null) actions.collapse() else back() }
    val editorBack = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(editorBack, isBackEnabled = LocalMobileUi.current && editing, onBackCompleted = dismiss)
    var latest by remember { mutableStateOf(false) }
    val main = key(latest) { rememberCommentFeed(cursorPaging = latest) { page, cursor ->
        s.repository.comments(song.id, latest, page, cursor ?: "0")
    } }
    val mainScroll = key(latest) { rememberLazyListState() }
    val focus = remember { FocusRequester() }
    val panel: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        LaunchedEffect(thread?.id) { focus.requestFocus() }
        val colors = MaterialTheme.colorScheme
        Surface(modifier.testTag("comments-panel").semantics { paneTitle = "歌曲评论" }
            .onPreviewKeyEvent {
                if (it.key != Key.Escape) false else {
                    if (it.type == KeyEventType.KeyDown) dismiss()
                    true
                }
            }.focusRequester(focus).focusable(), shape = listeningPanelShape(compact), color = colors.surfaceContainer) {
            Column(Modifier.padding(horizontal = if (compact) 18.dp else 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (thread == null) Artwork(song.sleeve, Modifier.size(52.dp), radius = 10.dp,
                        onPalette = { s.cacheTrackPalette(song.sleeve, it) })
                    else Action(Glyph.Back, "返回评论列表", { actions?.collapse(); select(null) }, tone = ActionTone.Tonal, size = 48.dp)
                    Column(Modifier.weight(1f)) {
                        MarqueeGroup {
                            MovingLabel(if (thread == null) song.name else "评论回复", MaterialTheme.typography.titleLarge, maxLines = 2)
                            MovingLabel(if (thread == null) song.artist else song.name, MaterialTheme.typography.bodyMedium, muted = true)
                        }
                    }
                    if (toggle != null) PinAction(dock != null, toggle)
                    Action(Glyph.Close, "关闭", close, tone = ActionTone.Ghost, size = 48.dp)
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .5f))
                CommentsContent(song.id, s.repository, main, mainScroll, latest, { actions?.collapse(); latest = it }, thread, drag, s.reduced) {
                    actions?.collapse()
                    select(it)
                }
            }
        }
    }
    if (dock != null) {
        panel(dock.padding(top = studio.iey.navigation.LocalCaptionSize.current.height), false)
        return
    }
    val reader: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val compact = maxWidth < 600.dp
            if (!LocalMobileUi.current) Box(Modifier.matchParentSize().pointerInput(close) { detectTapGestures { close() } })
            val width = if (compact) maxWidth else minOf(maxWidth, 420.dp)
            val height = if (compact) minOf(maxHeight * .84f, 660.dp) else maxHeight
            val size = Modifier.align(if (compact) Alignment.BottomCenter else Alignment.CenterEnd)
                .slidePanel(reveal, compact)
                .padding(top = studio.iey.navigation.LocalCaptionSize.current.height).size(width, height)
            panel(size, compact)
        }
    }
    if (LocalMobileUi.current) {
        reveal.Scrim("关闭歌曲评论", close = close)
        reader()
    } else Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false), content = reader)
}

private class CommentFeed {
    var comments by mutableStateOf(DistinctRows(SongComment::id))
    var revision = -1
    val rows get() = comments.items
    var total by mutableStateOf<Long?>(null)
    var page = 0
    var loadRequest by mutableIntStateOf(0)
    var cursor: String? = null
    var more by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)
}

@Composable
private fun rememberCommentFeed(cursorPaging: Boolean, load: suspend (Int, String?) -> CommentPage): CommentFeed {
    val feed = remember { CommentFeed() }
    val revision = LocalCommentActions.current?.revision ?: 0
    LaunchedEffect(feed.loadRequest, revision) {
        feed.loading = true
        feed.failed = false
        // Refresh in place after a write. Keep the old rows mounted until the
        // loaded pages are ready so LazyColumn retains its visible anchor.
        val refresh = revision != feed.revision
        val rows = if (refresh) DistinctRows(SongComment::id) else feed.comments
        var cursor = if (refresh) null else feed.cursor
        var page = if (refresh) 1 else feed.page + 1
        request({
            while (true) {
                val result = load(page, cursor)
                val added = rows.append(result.comments)
                val more = result.hasMore && added &&
                    (!cursorPaging || result.cursor != null && result.cursor != cursor)
                cursor = result.cursor
                if (!more || page >= feed.page) {
                    feed.page = page
                    feed.comments = rows
                    feed.cursor = cursor
                    feed.total = result.total
                    feed.more = more
                    feed.revision = revision
                    break
                }
                page++
            }
        }, {}, { feed.failed = true })
        feed.loading = false
    }
    return feed
}

@Composable
private fun ColumnScope.CommentsContent(songId: ULong, repo: IeyRepository, main: CommentFeed, mainScroll: LazyListState,
    latest: Boolean, sort: (Boolean) -> Unit, parent: SongComment?, drag: NavigationEvent?, reduced: Boolean, open: (SongComment) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val mobile = LocalMobileUi.current
    val duration = if (reduced) 0 else RouteTravelMillis
    // Preserve the initiating edge through release or cancellation.
    var edge by remember { mutableIntStateOf(NavigationEvent.EDGE_LEFT) }
    SideEffect {
        if (drag != null && parent != null) edge = drag.swipeEdge
    }
    val state = remember { SeekableTransitionState(parent) }
    val transition = rememberTransition(state, label = "评论回复")
    LaunchedEffect(parent, drag) {
        if (drag != null && parent != null) state.seekTo(drag.progress.coerceIn(0f, 1f), null)
        else state.animateTo(parent)
    }
    LaunchedEffect(transition.currentState, transition.isRunning) {
        if (!transition.isRunning && transition.currentState == null) edge = NavigationEvent.EDGE_LEFT
    }
    SharedTransitionLayout(Modifier.weight(1f)) {
        transition.AnimatedContent(Modifier.fillMaxSize(), transitionSpec = {
            val sign = if (targetState != null || edge == NavigationEvent.EDGE_RIGHT) 1 else -1
            if (mobile) {
                // Adjacent opaque lists stay legible even when the user holds halfway.
                slideInHorizontally(tween(duration, easing = LinearEasing)) { sign * it }
                    .togetherWith(slideOutHorizontally(tween(duration, easing = LinearEasing)) { -sign * it })
            } else {
                (slideInHorizontally(tween(duration, easing = LinearEasing)) { sign * it / 12 } +
                    fadeIn(tween(duration, easing = LinearEasing)))
                    .togetherWith(fadeOut(tween(duration, easing = LinearEasing)))
            }
        }) { selected ->
            if (selected == null) Column(Modifier.fillMaxSize()) {
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label("评论", MaterialTheme.typography.titleLarge)
                        main.total?.let { Label(it.grouped(), MaterialTheme.typography.labelLarge, muted = true) }
                        LocalCommentActions.current?.let { actions ->
                            QuietIconButton(onClick = {
                                actions.compose(null)
                                if (actions.editor != null) mainScroll.requestScrollToItem(0)
                            }, enabled = !actions.busy) { Icon(Glyph.Edit.vector(false), "写评论", Modifier.size(20.dp)) }
                        }
                    }
                    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                    ConnectedButtonGroup(listOf("最热", "最新"), if (latest) 1 else 0, Modifier.width(132.dp * scale)) { sort(it == 1) }
                }
                CommentList(main, mainScroll, open = open, transition = this@AnimatedContent)
            } else {
                val replies = rememberCommentFeed(cursorPaging = true) { _, cursor ->
                    repo.commentReplies(songId, selected.id, cursor?.toLong())
                }
                CommentList(replies, rememberLazyListState(), parent = main.rows.firstOrNull { it.id == selected.id } ?: selected, transition = this@AnimatedContent)
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.CommentList(feed: CommentFeed, scroll: LazyListState, parent: SongComment? = null, open: ((SongComment) -> Unit)? = null, transition: AnimatedVisibilityScope) {
    val colors = MaterialTheme.colorScheme
    val mobile = LocalMobileUi.current
    val actions = LocalCommentActions.current
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().imePadding().background(colors.surfaceContainer).testTag(if (parent == null) "comments-list" else "replies-list")) {
        if (parent == null && actions?.editor?.let { it.target == null } == true) {
            item(key = "new-comment") { InlineCommentEditor(null) }
        }
        if (parent != null) {
            item(key = "parent") {
                val shared = if (mobile) Modifier else Modifier.sharedBounds(rememberSharedContentState("comment/${parent.id}"), transition)
                Column(shared.fillMaxWidth().padding(top = 12.dp)
                    .background(lerp(colors.surfaceContainerHigh, colors.secondaryContainer, .28f), RoundedCornerShape(18.dp))
                    .padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        AccountAvatar(parent.avatarUrl, Modifier.size(32.dp), 17.dp)
                        CommentByline(parent)
                    }
                    Spacer(Modifier.height(10.dp))
                    CommentText(parent)
                    parent.quote?.let { QuotedReply(it) }
                    if (actions != null || parent.likes > 0) {
                        Row(Modifier.align(Alignment.End).padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CommentButtons(actions, parent, allowDelete = false)
                        }
                        InlineCommentEditor(parent)
                    }
                }
                Label("全部回复　${(feed.total ?: parent.replyCount).grouped()}", MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
            }
        }
        items(feed.rows, key = { it.id.toString() }) { comment ->
            Box(if (!mobile && parent == null) Modifier.sharedBounds(rememberSharedContentState("comment/${comment.id}"), transition) else Modifier) {
                CommentRow(comment, open = open)
            }
        }
        // A retained footer key would pin the viewport to the bottom when new rows arrive.
        item(key = "footer-${feed.rows.size}") {
            val noun = if (parent == null) "评论" else "回复"
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                when {
                    feed.loading -> CircularProgressIndicator(Modifier.size(24.dp))
                    feed.failed -> TextButton(onClick = { feed.loadRequest++ }) { Text("${noun}加载失败，重试") }
                    feed.more -> TextButton(onClick = { feed.loading = true; feed.loadRequest++ }) { Text("加载更多$noun") }
                    feed.rows.isEmpty() -> Label("还没有$noun", muted = true)
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: SongComment, open: ((SongComment) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().testTag("comment-row").padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountAvatar(comment.avatarUrl, Modifier.size(32.dp), 17.dp)
        Column(Modifier.weight(1f)) {
            CommentByline(comment)
            Spacer(Modifier.height(5.dp))
            CommentText(comment)
            comment.quote?.let { QuotedReply(it) }
            val actions = LocalCommentActions.current
            if (actions != null || comment.likes > 0 || open != null && comment.replyCount > 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (open != null && comment.replyCount > 0) {
                        TextButton(onClick = { open(comment) }, modifier = Modifier.testTag("open-replies-${comment.id}"),
                            contentPadding = PaddingValues(horizontal = 8.dp), colors = ButtonDefaults.textButtonColors(contentColor = colors.secondary)) {
                            Text("${comment.replyCount.grouped()} 条回复", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    CommentButtons(actions, comment)
                }
            }
            InlineCommentEditor(comment)
            Spacer(Modifier.height(if (open != null && comment.replyCount > 0) 2.dp else 12.dp))
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = .4f))
        }
    }
}

@Composable
private fun CommentButtons(actions: CommentActions?, comment: SongComment, allowDelete: Boolean = true) {
    val enabled = actions?.busy == false
    val colors = MaterialTheme.colorScheme
    if (actions != null) {
        if (allowDelete && comment.authorId == actions.owner) {
            ControlHint("删除") {
                QuietIconButton({ actions.confirmDelete(comment) }, enabled = enabled) {
                    Icon(Glyph.Delete.vector(false), "删除", Modifier.size(20.dp))
                }
            }
        }
        if (actions.editor?.target?.id != comment.id) ControlHint("回复") {
            QuietIconButton({ actions.compose(comment) }, enabled = enabled, modifier = Modifier.testTag("reply-${comment.id}")) {
                Icon(Glyph.Reply.vector(false), "回复", Modifier.size(22.dp))
            }
        }
    }
    if (actions == null && comment.likes == 0L) return
    val name = if (comment.liked) "取消点赞" else "点赞"
    val count = comment.likes.grouped()
    val tint = if (comment.liked) colors.primary else colors.onSurfaceVariant
    @Composable fun LikeCount() {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Symbol(Glyph.Thumb, Modifier.size(19.dp), tint, filled = comment.liked)
            if (comment.likes > 0) Label(count, MaterialTheme.typography.labelMedium, color = tint)
        }
    }
    if (actions == null) Box(Modifier.semantics { contentDescription = "$count 人赞过" }) { LikeCount() }
    else ControlHint(name) {
        TextButton({ actions.like(comment) }, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp).semantics {
                contentDescription = name
                selected = comment.liked
            }) { LikeCount() }
    }
}

internal fun Long.grouped() = toString().reversed().chunked(3).joinToString(",").reversed()

@Composable
private fun CommentByline(comment: SongComment) {
    val date = remember(comment.timeMs) {
        Instant.fromEpochMilliseconds(comment.timeMs).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(comment.author, MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
        Label(date, MaterialTheme.typography.labelSmall, muted = true)
    }
}

@Composable
private fun CommentText(comment: SongComment) {
    SelectionContainer {
        CommentBody(comment.content, Modifier.testTag("comment-content-${comment.id}"), style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal
        ))
    }
}

@Composable
private fun QuotedReply(quote: String) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember(quote) { mutableStateOf(false) }
    var clipped by remember(quote) { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    CommentBody(quote, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh)
        .then(if (clipped || expanded) Modifier.clickable(onClickLabel = if (expanded) "收起引用" else "展开引用") {
            expanded = !expanded
        } else Modifier).padding(10.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
}


@Composable
internal fun PinAction(pinned: Boolean, toggle: () -> Unit) {
    Action(Glyph.Pin, if (pinned) "取消固定" else "固定", toggle,
        if (pinned) ActionTone.Tonal else ActionTone.Ghost, size = 48.dp, filled = pinned,
        modifier = Modifier.semantics { selected = pinned })
}

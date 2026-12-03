@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.rememberNavigationEventState
import studio.iey.navigation.backEvent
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
import studio.iey.theme.DesktopContentTop
import studio.iey.theme.DesktopContentEdge
import studio.iey.theme.ContentCornerRadius
import studio.iey.navigation.PlayerState
import studio.iey.navigation.DistinctRows
import studio.iey.navigation.request

@Composable
internal fun ListeningWorkspace(s: PlayerState, canvas: @Composable BoxWithConstraintsScope.(Boolean, (() -> Unit)?) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val mobile = LocalMobileUi.current
        val current = s.commentsTrack
        var pinned by remember { mutableStateOf(false) }
        var lyrics by remember { mutableStateOf(false) }
        val canPin = !mobile && maxWidth >= 1120.dp
        val docked = canPin && pinned && (s.queue || current != null)
        val width = (maxWidth * .30f).coerceIn(352.dp, 456.dp)
        val toggle: (() -> Unit)? = if (canPin) ({ pinned = !pinned }) else null
        BoxWithConstraints(Modifier.fillMaxSize().padding(end = if (docked) width else 0.dp)) {
            canvas(docked, toggle)
        }
        val side = Modifier.align(Alignment.CenterEnd).width(width).fillMaxHeight().safeDrawingPadding()
        if (docked && current == null && s.queue) {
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
                            PinAction(true) { pinned = false; lyrics = false }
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
        NavigationBackHandler(event, isBackEnabled = mobile && current != null, onBackCompleted = back)
        val drag = event.transitionState.backEvent
        val reveal = panelVisibility(current != null, drag.takeIf { thread == null })
        SideEffect { if (current != null || reveal == 0f) retained = current }
        if (song != null) key(song.id) {
            EditableComments(s, song.id) {
                SongCommentReader(song, s.repository, reveal, thread, drag, s.reduced, { thread = it }, back, close, if (docked) side else null, toggle)
            }
        }
    }
}

@Composable
private fun SongCommentReader(song: TrackSummary, repo: IeyRepository, reveal: Float, thread: SongComment?,
    drag: NavigationEvent?, reduced: Boolean, select: (SongComment?) -> Unit, back: () -> Unit, close: () -> Unit, dock: Modifier?, toggle: (() -> Unit)?) {
    var latest by remember { mutableStateOf(false) }
    val main = key(latest) { rememberCommentFeed(cursorPaging = latest) { page, cursor ->
        repo.comments(song.id, latest, page, cursor ?: "0")
    } }
    val mainScroll = key(latest) { rememberLazyListState() }
    val focus = remember { FocusRequester() }
    val panel: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        LaunchedEffect(thread?.id) { focus.requestFocus() }
        val colors = MaterialTheme.colorScheme
        val shape = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
        Surface(modifier.testTag("comments-panel").semantics { paneTitle = "歌曲评论" }
            .onPreviewKeyEvent {
                if (it.key != Key.Escape) false else {
                    if (it.type == KeyEventType.KeyDown) back()
                    true
                }
            }.focusRequester(focus).focusable(), shape = shape, color = colors.surfaceContainerLow) {
            Column(Modifier.padding(horizontal = if (compact) 18.dp else 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (thread == null) Artwork(song.sleeve, Modifier.size(52.dp), radius = 10.dp)
                    else Action(Glyph.Back, "返回评论列表", { select(null) }, tone = ActionTone.Tonal, size = 48.dp)
                    Column(Modifier.weight(1f)) {
                        Label(if (thread == null) song.name else "评论回复", MaterialTheme.typography.titleLarge, maxLines = 2)
                        Label(if (thread == null) song.artist else song.name, MaterialTheme.typography.bodyMedium, muted = true)
                    }
                    if (toggle != null) PinAction(dock != null, toggle)
                    Action(Glyph.Close, "关闭", close, tone = ActionTone.Ghost, size = 48.dp)
                }
                LocalCommentActions.current?.let { actions ->
                    TextButton(onClick = { actions.edit("post", thread) }) { Text(if (thread == null) "写评论" else "回复这条评论") }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .5f))
                CommentsContent(song.id, repo, main, mainScroll, latest, { latest = it }, thread, drag, reduced, select)
            }
        }
    }
    if (dock != null) {
        panel(dock, false)
        return
    }
    val reader: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val compact = maxWidth < 600.dp
            if (!LocalMobileUi.current) Box(Modifier.matchParentSize().pointerInput(close) { detectTapGestures { close() } })
            val width = if (compact) maxWidth else minOf(maxWidth, 420.dp)
            val height = if (compact) minOf(maxHeight * .84f, 660.dp) else maxHeight
            val size = Modifier.align(if (compact) Alignment.BottomCenter else Alignment.CenterEnd)
                .offset(if (compact) 0.dp else width * (1f - reveal), if (compact) height * (1f - reveal) else 0.dp)
                .size(width, height)
            panel(size, compact)
        }
    }
    if (LocalMobileUi.current) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .42f * reveal))
            .pointerInput(close) { detectTapGestures { close() } })
        reader()
    } else Dialog(back, properties = DialogProperties(usePlatformDefaultWidth = false), content = reader)
}

private class CommentFeed {
    val comments = DistinctRows(SongComment::id)
    val rows get() = comments.items
    var total by mutableStateOf<Long?>(null)
    var page by mutableIntStateOf(1)
    var retry by mutableIntStateOf(0)
    var cursor: String? = null
    var more by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)
}

@Composable
private fun rememberCommentFeed(cursorPaging: Boolean, load: suspend (Int, String?) -> CommentPage): CommentFeed {
    val feed = remember { CommentFeed() }
    LaunchedEffect(feed.page, feed.retry) {
        feed.loading = true
        feed.failed = false
        request({ load(feed.page, feed.cursor) }, { result ->
            val added = feed.comments.append(result.comments)
            feed.more = result.hasMore && added &&
                (!cursorPaging || result.cursor != null && result.cursor != feed.cursor)
            feed.cursor = result.cursor
            feed.total = result.total
        }, { feed.failed = true })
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
                    }
                    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                    ConnectedButtonGroup(listOf("最热", "最新"), if (latest) 1 else 0, Modifier.width(132.dp * scale)) { sort(it == 1) }
                }
                CommentList(main, mainScroll, open = open, transition = this@AnimatedContent)
            } else {
                val replies = rememberCommentFeed(cursorPaging = true) { _, cursor ->
                    repo.commentReplies(songId, selected.id, cursor?.toLong())
                }
                CommentList(replies, rememberLazyListState(), parent = selected, transition = this@AnimatedContent)
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.CommentList(feed: CommentFeed, scroll: LazyListState, parent: SongComment? = null, open: ((SongComment) -> Unit)? = null, transition: AnimatedVisibilityScope) {
    val colors = MaterialTheme.colorScheme
    val mobile = LocalMobileUi.current
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().background(colors.surfaceContainerLow).testTag(if (parent == null) "comments-list" else "replies-list")) {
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
                    if (parent.likes > 0) Label("${parent.likes.grouped()} 人赞过", MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.End).padding(top = 8.dp), muted = true)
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
                    feed.failed -> TextButton(onClick = { feed.retry++ }) { Text("${noun}加载失败，重试") }
                    feed.more -> TextButton(onClick = { feed.loading = true; feed.page++ }) { Text("加载更多$noun") }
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
                    if (actions != null) {
                        TextButton(onClick = { actions.edit("post", comment) }) { Text("回复") }
                        if (comment.authorId == actions.owner) TextButton(onClick = { actions.edit("delete", comment) }) { Text("删除") }
                        TextButton(onClick = { actions.edit(if (comment.liked) "unlike" else "like", comment) }) {
                            Text((if (comment.liked) "已赞 " else "赞 ") + comment.likes.grouped())
                        }
                    } else if (comment.likes > 0) Label("${comment.likes.grouped()} 人赞过", MaterialTheme.typography.labelSmall, muted = true)
                }
            }
            Spacer(Modifier.height(if (open != null && comment.replyCount > 0) 2.dp else 12.dp))
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = .4f))
        }
    }
}

private fun Long.grouped() = toString().reversed().chunked(3).joinToString(",").reversed()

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
    Action(if (pinned) Glyph.Unpin else Glyph.Pin, if (pinned) "取消固定" else "固定",
        toggle, ActionTone.Ghost, size = 48.dp)
}

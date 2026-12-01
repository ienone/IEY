@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.LocalPlaybackKeyboard
import studio.iey.navigation.PlayerState
import studio.iey.navigation.request
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

@Composable
internal fun WorkspaceWithComments(s: PlayerState, canvas: @Composable BoxWithConstraintsScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide = maxWidth >= 1180.dp
        val width = (maxWidth * .32f).coerceIn(350.dp, 440.dp)
        val song = s.commentsTrack
        val docking = updateTransition(if (wide) song else null, label = "评论侧栏")
        val sheetWidth by docking.animateDp(transitionSpec = {
            if (s.reduced) snap() else MaterialTheme.motionScheme.fastSpatialSpec()
        }) { if (it == null) 0.dp else width }
        val keyboard = LocalPlaybackKeyboard.current
        DisposableEffect(keyboard, wide) {
            keyboard?.dockedComments = wide
            onDispose { keyboard?.dockedComments = false }
        }
        Row(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), content = canvas)
            val visible = song ?: docking.currentState
            if (visible != null) key(visible.id) {
                SongCommentReader(visible, s.repository, if (wide) width else null, sheetWidth,
                    backEnabled = song != null && !s.queue && !s.audioInfo, close = { s.commentsTrack = null })
            }
        }
    }
}

@Composable
private fun SongCommentReader(song: TrackSummary, repo: IeyRepository, dockWidth: Dp?, sheetWidth: Dp,
    backEnabled: Boolean, close: () -> Unit) {
    var thread by remember { mutableStateOf<SongComment?>(null) }
    var latest by remember { mutableStateOf(false) }
    val back = { if (thread != null) thread = null else close() }
    val main = key(latest) { rememberCommentFeed(cursorPaging = latest) { page, cursor ->
        repo.comments(song.id, latest, page, cursor ?: "0")
    } }
    val mainScroll = key(latest) { rememberLazyListState() }
    val focus = remember { FocusRequester() }
    val panel: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        LaunchedEffect(thread?.id, dockWidth == null) { focus.requestFocus() }
        val colors = MaterialTheme.colorScheme
        val shape = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(24.dp)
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
                    else Action(Glyph.Back, "返回评论列表", { thread = null }, tone = ActionTone.Tonal, size = 48.dp)
                    Column(Modifier.weight(1f)) {
                        Label(if (thread == null) song.name else "评论回复", MaterialTheme.typography.titleLarge, maxLines = 2)
                        Label(if (thread == null) song.artist else song.name, MaterialTheme.typography.bodyMedium, muted = true)
                    }
                    Action(Glyph.Close, "关闭", close, tone = ActionTone.Ghost, size = 48.dp)
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .5f))
                CommentsContent(song.id, repo, main, mainScroll, latest, { latest = it }, thread) { thread = it }
            }
        }
    }
    if (dockWidth != null) {
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = backEnabled, onBackCompleted = back)
        Box(Modifier.width(sheetWidth.coerceAtLeast(0.dp)).fillMaxHeight().clipToBounds(),
            contentAlignment = Alignment.CenterEnd) {
            panel(Modifier.wrapContentWidth(Alignment.End, unbounded = true).requiredWidth(dockWidth)
                .fillMaxHeight().safeDrawingPadding().padding(start = 2.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), false)
        }
    } else Dialog(back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val compact = maxWidth < 600.dp
            Box(Modifier.matchParentSize().pointerInput(close) { detectTapGestures { close() } })
            val size = if (compact) Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.92f)
                else Modifier.align(Alignment.CenterEnd).padding(12.dp).width(460.dp).fillMaxHeight()
            panel(size, compact)
        }
    }
}

private class CommentFeed {
    var rows by mutableStateOf(emptyList<SongComment>())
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
            val rows = (feed.rows + result.comments).distinctBy { it.id }
            feed.more = result.hasMore && rows.size > feed.rows.size &&
                (!cursorPaging || result.cursor != null && result.cursor != feed.cursor)
            feed.rows = rows
            feed.cursor = result.cursor
            feed.total = result.total
        }, { feed.failed = true })
        feed.loading = false
    }
    return feed
}

@Composable
private fun ColumnScope.CommentsContent(songId: ULong, repo: IeyRepository, main: CommentFeed, mainScroll: LazyListState,
    latest: Boolean, sort: (Boolean) -> Unit, parent: SongComment?, open: (SongComment) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    key(repo, songId, latest) {
        AnimatedContent(parent, Modifier.weight(1f), transitionSpec = {
            val sign = if (targetState == null) -1 else 1
            (slideInHorizontally(motion.defaultSpatialSpec()) { sign * it / 12 } + fadeIn(motion.defaultEffectsSpec()))
                .togetherWith(fadeOut(motion.fastEffectsSpec()))
        }) { selected ->
            if (selected == null) Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("评论", MaterialTheme.typography.titleLarge)
                    main.total?.let { Label(it.grouped(), MaterialTheme.typography.labelLarge, muted = true) }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.clip(CircleShape).background(colors.surfaceContainerHigh).selectableGroup().padding(2.dp)) {
                        listOf("最热", "最新").forEachIndexed { index, title ->
                            val active = (index == 1) == latest
                            Box(Modifier.clip(CircleShape).then(if (active) Modifier.background(colors.secondaryContainer) else Modifier)
                                .selectable(active, role = Role.Tab) { sort(index == 1) }
                                .heightIn(min = 44.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                                Label(title, MaterialTheme.typography.labelLarge, color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                CommentList(main, mainScroll, open = open)
            } else {
                val replies = rememberCommentFeed(cursorPaging = true) { _, cursor ->
                    repo.commentReplies(songId, selected.id, cursor?.toLong())
                }
                CommentList(replies, rememberLazyListState(), parent = selected)
            }
        }
    }
}

@Composable
private fun CommentList(feed: CommentFeed, scroll: LazyListState, parent: SongComment? = null, open: ((SongComment) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().testTag(if (parent == null) "comments-list" else "replies-list")) {
        if (parent != null) {
            item(key = "parent") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)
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
                Label("全部回复 · ${(feed.total ?: parent.replyCount).grouped()}", MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
            }
        }
        items(feed.rows, key = { it.id.toString() }) { comment ->
            CommentRow(comment, open = open)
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
            if (comment.likes > 0 || open != null && comment.replyCount > 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (open != null && comment.replyCount > 0) {
                        TextButton(onClick = { open(comment) }, modifier = Modifier.testTag("open-replies-${comment.id}"),
                            contentPadding = PaddingValues(horizontal = 8.dp), colors = ButtonDefaults.textButtonColors(contentColor = colors.secondary)) {
                            Text("${comment.replyCount.grouped()} 条回复", style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.width(4.dp))
                            Symbol(Glyph.Forward, Modifier.size(14.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (comment.likes > 0) Label("${comment.likes.grouped()} 人赞过", MaterialTheme.typography.labelSmall, muted = true)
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

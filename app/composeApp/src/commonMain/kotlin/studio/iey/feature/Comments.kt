@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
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
import studio.iey.navigation.PlayerState
import studio.iey.navigation.request

@Composable
internal fun WorkspaceWithComments(s: PlayerState, canvas: @Composable BoxWithConstraintsScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        canvas()
        val transition = updateTransition(s.commentsTrack, label = "歌曲评论面板")
        val motion = MaterialTheme.motionScheme
        val reveal by transition.animateFloat(transitionSpec = { if (s.reduced) snap() else motion.defaultSpatialSpec() }) {
            if (it == null) 0f else 1f
        }
        val song = transition.targetState ?: transition.currentState
        if (song != null) key(song.id) {
            SongCommentReader(song, s.repository, reveal.coerceIn(0f, 1f)) { s.commentsTrack = null }
        }
    }
}

@Composable
private fun SongCommentReader(song: TrackSummary, repo: IeyRepository, reveal: Float, close: () -> Unit) {
    var thread by remember { mutableStateOf<SongComment?>(null) }
    var latest by remember { mutableStateOf(false) }
    val back = { if (thread != null) thread = null else close() }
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
    Dialog(back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val compact = maxWidth < 600.dp
            Box(Modifier.matchParentSize().pointerInput(close) { detectTapGestures { close() } })
            val width = if (compact) maxWidth else minOf(maxWidth, 420.dp)
            val height = if (compact) minOf(maxHeight * .84f, 660.dp) else maxHeight
            val size = Modifier.align(if (compact) Alignment.BottomCenter else Alignment.CenterEnd)
                .offset(if (compact) 0.dp else width * (1f - reveal), if (compact) height * (1f - reveal) else 0.dp)
                .size(width, height)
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
    SharedTransitionLayout(Modifier.weight(1f)) {
        AnimatedContent(parent, Modifier.fillMaxSize(), transitionSpec = {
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
                    SlidingTabs(listOf("最热", "最新"), if (latest) 1 else 0, Modifier.width(120.dp)) { sort(it == 1) }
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
    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().testTag(if (parent == null) "comments-list" else "replies-list")) {
        if (parent != null) {
            item(key = "parent") {
                Column(Modifier.sharedBounds(rememberSharedContentState("comment/${parent.id}"), transition).fillMaxWidth().padding(top = 12.dp)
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
            Box(if (parent == null) Modifier.sharedBounds(rememberSharedContentState("comment/${comment.id}"), transition) else Modifier) {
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
            if (comment.likes > 0 || open != null && comment.replyCount > 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (open != null && comment.replyCount > 0) {
                        TextButton(onClick = { open(comment) }, modifier = Modifier.testTag("open-replies-${comment.id}"),
                            contentPadding = PaddingValues(horizontal = 8.dp), colors = ButtonDefaults.textButtonColors(contentColor = colors.secondary)) {
                            Text("${comment.replyCount.grouped()} 条回复", style = MaterialTheme.typography.labelMedium)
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

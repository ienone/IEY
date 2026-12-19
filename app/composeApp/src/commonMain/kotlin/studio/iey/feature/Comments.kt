@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.DistinctRows
import studio.iey.navigation.request

internal fun listeningPanelShape(compact: Boolean) = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)

@Composable
internal fun SongCommentReader(song: TrackSummary, s: PlayerState, thread: SongComment?,
    drag: NavigationEvent?, select: (SongComment?) -> Unit, back: () -> Unit, compact: Boolean) {
    val actions = LocalCommentActions.current
    val editing = actions?.editor != null
    val dismiss = { if (actions?.editor != null) actions.collapse() else back() }
    val editorBack = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(editorBack, isBackEnabled = LocalMobileUi.current && editing, onBackCompleted = dismiss)
    var latest by androidx.compose.runtime.saveable.rememberSaveable(song.id.toString()) { mutableStateOf(false) }
    val main = key(latest) { rememberCommentFeed(cursorPaging = latest) { page, cursor ->
        s.repository.comments(song.id, latest, page, cursor ?: "0")
    } }
    val mainScroll = key(latest) { rememberLazyListState() }
    val focus = remember { FocusRequester() }
    val modifier = Modifier.fillMaxSize()
    LaunchedEffect(thread?.id) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    Surface(modifier.testTag("comments-panel").semantics { paneTitle = "歌曲评论" }
        .onPreviewKeyEvent {
            if (it.key != Key.Escape) false else {
                if (it.type == KeyEventType.KeyDown) dismiss()
                true
            }
        }.focusRequester(focus).focusable(), shape = androidx.compose.ui.graphics.RectangleShape, color = colors.surfaceContainer) {
        Column(Modifier.padding(horizontal = if (compact) 18.dp else 20.dp)) {
            Row(Modifier.fillMaxWidth().testTag("comments-header").padding(top = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                    Artwork(song.sleeve, Modifier.fillMaxSize(), radius = 10.dp,
                        onPalette = { s.cacheTrackPalette(song.sleeve, it) })
                    androidx.compose.animation.AnimatedVisibility(thread != null, enter = fadeIn(), exit = fadeOut()) {
                        Action(Glyph.Back, "返回评论列表", { actions?.collapse(); select(null) }, tone = ActionTone.Tonal, size = 48.dp)
                    }
                }
                Column(Modifier.weight(1f)) {
                    MarqueeGroup {
                        MovingLabel(song.name, MaterialTheme.typography.titleMedium, maxLines = 1)
                        MovingLabel(song.artist, MaterialTheme.typography.bodyMedium, muted = true)
                    }
                }
                if (compact) Action(Glyph.Close, "关闭", s::closePane, tone = ActionTone.Ghost, size = 48.dp)
            }
            CommentsContent(song.id, s, main, mainScroll, latest, { actions?.collapse(); latest = it }, thread, drag, s.reduced) {
                actions?.collapse()
                select(it)
            }
        }
    }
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
private fun ColumnScope.CommentsContent(songId: ULong, s: PlayerState, main: CommentFeed, mainScroll: LazyListState,
    latest: Boolean, sort: (Boolean) -> Unit, parent: SongComment?, drag: NavigationEvent?, reduced: Boolean, open: (SongComment) -> Unit) {
    val reveal = remember(songId) { RowReveal() }
    PaneStack(parent, drag?.progress, reduced, Modifier.weight(1f).fillMaxWidth(), reveal,
        surface = MaterialTheme.colorScheme.surfaceContainer, main = {
        Column(Modifier.fillMaxSize()) {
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
                ConnectedButtonGroup(listOf("最热", "最新"), if (latest) 1 else 0,
                    Modifier.width(132.dp * scale), linkedPress = !reduced) { sort(it == 1) }
            }
            CommentList(s, main, mainScroll, reveal = reveal, open = open)
        }
    }) { selected ->
        key(selected.id) {
            val replies = rememberCommentFeed(cursorPaging = true) { _, cursor ->
                s.repository.commentReplies(songId, selected.id, cursor?.toLong())
            }
            CommentList(s, replies, rememberLazyListState(), parent = main.rows.firstOrNull { it.id == selected.id } ?: selected)
        }
    }
}

@Composable
private fun CommentList(s: PlayerState, feed: CommentFeed, scroll: LazyListState,
    parent: SongComment? = null, reveal: RowReveal? = null, open: ((SongComment) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val actions = LocalCommentActions.current
    ContentList(state = scroll, kind = ListContent.Comments, modifier = Modifier.fillMaxSize().background(colors.surfaceContainer).testTag(if (parent == null) "comments-list" else "replies-list")) {
        if (parent == null && actions?.editor?.let { it.target == null } == true) {
            item(key = "new-comment") { InlineCommentEditor(null) }
        }
        if (parent != null) {
            item(key = "parent") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)
                    .background(lerp(colors.surfaceContainerHigh, colors.secondaryContainer, .28f), RoundedCornerShape(18.dp))
                    .padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        CommentAvatar(s, parent)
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
            if (open != null && reveal != null) {
                val row = remember { ListRowBounds() }
                Box(row.modifier) {
                    CommentRow(s, comment) {
                        reveal.capture(row.coordinates)
                        open(it)
                    }
                }
            } else CommentRow(s, comment)
        }
        // A retained footer key would pin the viewport to the bottom when new rows arrive.
        item(key = "footer-${feed.rows.size}") {
            val noun = if (parent == null) "评论" else "回复"
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                when {
                    feed.loading -> BusyIndicator(Modifier.size(24.dp))
                    feed.failed -> TextButton(onClick = { feed.loadRequest++ }) { Text("${noun}加载失败，重试") }
                    feed.more -> TextButton(onClick = { feed.loading = true; feed.loadRequest++ }) { Text("加载更多$noun") }
                    feed.rows.isEmpty() -> Label("还没有$noun", muted = true)
                }
            }
        }
    }
}

@Composable
private fun CommentAvatar(s: PlayerState, comment: SongComment) {
    val docked = LocalPaneDocked.current
    val id = comment.authorId
    val link = if (id == null) Modifier else Modifier.clickable(onClickLabel = "查看个人主页") {
        s.openPerson(Correspondent(id, comment.author, comment.avatarUrl), docked)
    }
    AccountAvatar(comment.avatarUrl, Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape).then(link), 17.dp)
}

@Composable
private fun CommentRow(s: PlayerState, comment: SongComment, open: ((SongComment) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().testTag("comment-row").padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CommentAvatar(s, comment)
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
        val reaction = rememberReaction(comment.id, comment.liked, colors.primary) { actions.like(comment) }
        TextButton(reaction.click, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp).then(reaction.effect).semantics {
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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.request

@Composable
internal fun SongCommentsDialog(song: TrackSummary, repo: IeyRepository, close: () -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val compact = maxWidth < 600.dp
            val colors = MaterialTheme.colorScheme
            Box(Modifier.matchParentSize().pointerInput(close) { detectTapGestures { close() } })
            val panel = if (compact) Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.92f)
                else Modifier.align(Alignment.CenterEnd).padding(12.dp).width(460.dp).fillMaxHeight()
            val shape = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(24.dp)
            Surface(panel.testTag("comments-panel").semantics { paneTitle = "歌曲评论" }, shape = shape,
                color = colors.surfaceContainerLow) {
                Column(Modifier.padding(horizontal = if (compact) 18.dp else 24.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(song.sleeve, Modifier.size(56.dp), radius = 10.dp)
                        Column(Modifier.weight(1f)) {
                            Label(song.name, MaterialTheme.typography.titleLarge, maxLines = 2)
                            Label(song.artist, MaterialTheme.typography.bodyMedium, muted = true)
                        }
                        Action(Glyph.Close, "关闭", close, tone = ActionTone.Ghost, size = 44.dp)
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .5f))
                    CommentsContent(song.id, repo)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CommentsContent(songId: ULong, repo: IeyRepository) {
    val colors = MaterialTheme.colorScheme
    var latest by remember(songId) { mutableStateOf(false) }
    var total by remember(songId) { mutableStateOf<Long?>(null) }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Label("评论", MaterialTheme.typography.titleLarge)
        total?.let { Label(it.toString(), MaterialTheme.typography.labelLarge, muted = true) }
        Spacer(Modifier.weight(1f))
        Row(Modifier.clip(CircleShape).background(colors.surfaceContainerHigh).selectableGroup().padding(3.dp)) {
            listOf("最热", "最新").forEachIndexed { index, title ->
                val selected = (index == 1) == latest
                Box(Modifier.clip(CircleShape).then(if (selected) Modifier.background(colors.secondaryContainer) else Modifier)
                    .selectable(selected, role = Role.Tab) { latest = index == 1 }
                    .padding(horizontal = 13.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Label(title, MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
    key(songId, latest) {
        var page by remember { mutableIntStateOf(1) }
        var cursor by remember { mutableStateOf("0") }
        var retry by remember { mutableIntStateOf(0) }
        var rows by remember { mutableStateOf(emptyList<SongComment>()) }
        var more by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(repo, page, retry) {
            loading = true
            failed = false
            request(
                { repo.comments(songId, latest, page, cursor) },
                { result ->
                    val merged = (rows + result.comments).distinctBy { it.id }
                    more = result.hasMore && merged.size > rows.size &&
                        (!latest || result.cursor != null && result.cursor != cursor)
                    rows = merged
                    total = result.total
                    cursor = result.cursor ?: "0"
                },
                { failed = true },
            )
            loading = false
        }
        LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(rows, key = { it.id.toString() }) { comment ->
                CommentRow(comment)
            }
            item {
                Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(24.dp))
                        failed -> TextButton(onClick = { retry++ }) { Text("评论加载失败，重试") }
                        more -> TextButton(onClick = { loading = true; page++ }) { Text("加载更多评论") }
                        rows.isEmpty() -> Label("还没有评论", muted = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: SongComment) {
    val colors = MaterialTheme.colorScheme
    val date = remember(comment.timeMs) {
        Instant.fromEpochMilliseconds(comment.timeMs).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    }
    Row(Modifier.fillMaxWidth().testTag("comment-row").padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountAvatar(comment.avatarUrl, Modifier.size(32.dp), 17.dp)
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(comment.author, MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
                Label(date, MaterialTheme.typography.labelSmall, muted = true)
            }
            Spacer(Modifier.height(5.dp))
            Text(comment.content, style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 15.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal
            ))
            comment.quote?.let { quote ->
                Spacer(Modifier.height(8.dp))
                Text(quote, Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(8.dp))
                    .padding(10.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (comment.likes > 0) {
                Spacer(Modifier.height(6.dp))
                Label("${comment.likes} 人赞过", MaterialTheme.typography.labelSmall, muted = true)
            }
            Spacer(Modifier.height(13.dp))
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = .4f))
        }
    }
}

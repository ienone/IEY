@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
        Surface(
            Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 680.dp)
                .fillMaxHeight(.9f).semantics { paneTitle = "歌曲评论" },
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 16.dp)) {
                var latest by remember(song.id) { mutableStateOf(false) }
                key(song.id, latest) {
                    var page by remember { mutableIntStateOf(1) }
                    var cursor by remember { mutableStateOf("0") }
                    var retry by remember { mutableIntStateOf(0) }
                    var rows by remember { mutableStateOf(emptyList<SongComment>()) }
                    var total by remember { mutableStateOf<Long?>(null) }
                    var more by remember { mutableStateOf(false) }
                    var loading by remember { mutableStateOf(true) }
                    var failed by remember { mutableStateOf(false) }
                    LaunchedEffect(repo, page, retry) {
                        loading = true
                        failed = false
                        request(
                            { repo.comments(song.id, latest, page, cursor) },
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label(total?.let { "评论 · $it" } ?: "评论", MaterialTheme.typography.headlineSmall)
                            Label(song.name, MaterialTheme.typography.bodyMedium, muted = true)
                        }
                        TextButton(onClick = close) { Text("关闭") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!latest, { latest = false }, label = { Text("最热") })
                        FilterChip(latest, { latest = true }, label = { Text("最新") })
                    }
                    LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxWidth().weight(1f)) {
                        items(rows, key = { it.id.toString() }) { comment ->
                            Column(Modifier.fillMaxWidth().testTag("comment-row").padding(vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Label(comment.author, MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    if (comment.likes > 0) Label("${comment.likes} 人赞过", MaterialTheme.typography.labelSmall, muted = true)
                                }
                                Text(comment.content, style = MaterialTheme.typography.bodyLarge)
                                comment.quote?.let {
                                    Text(it, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(10.dp))
                                        .padding(10.dp), style = MaterialTheme.typography.bodySmall)
                                }
                                val date = remember(comment.timeMs) {
                                    Instant.fromEpochMilliseconds(comment.timeMs).toLocalDateTime(TimeZone.currentSystemDefault()).date
                                }
                                Label(date.toString(), MaterialTheme.typography.labelSmall, muted = true)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
        }
    }
}

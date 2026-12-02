@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import studio.iey.data.artist
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PlaylistDestination

@Composable
internal fun PlaylistDestinationDialog(s: PlayerState, target: PlaylistDestination) {
    val window = LocalWindowInfo.current.containerDpSize
    val close = { s.playlistDestination = null }
    val compact = window.width < 600.dp
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var query by remember(target) { mutableStateOf("") }
    val destinations = s.editablePlaylists
    val visible = remember(query, destinations) { destinations.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().heightIn(max = window.height * if (compact) .85f else .9f)
            .padding(horizontal = 18.dp).testTag("playlist-destination").semantics { paneTitle = "收藏到歌单" }) {
            Row(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 18.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(target.song.sleeve, Modifier.size(60.dp), radius = 10.dp)
                Column(Modifier.weight(1f)) {
                    Label("收藏到歌单", MaterialTheme.typography.labelLarge, color = colors.primary)
                    Label(target.song.name, MaterialTheme.typography.headlineSmall, maxLines = 2)
                    Label(target.song.artist, MaterialTheme.typography.bodySmall, muted = true)
                }
                Action(Glyph.Close, "关闭歌单选择", close, tone = ActionTone.Ghost, size = 48.dp)
            }
            if (destinations.size >= 8) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    singleLine = true, label = { Text("搜索我的歌单") }, leadingIcon = { Symbol(Glyph.Search) },
                    shape = RoundedCornerShape(16.dp))
            }
            val failedToLoad = s.feedStatus[Feed.Lists] == "加载失败" || s.feedStatus[Feed.Account] == "加载失败"
            if (failedToLoad || !s.libraryListsReady || s.account == null || visible.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                    when {
                        failedToLoad -> TextButton(onClick = { scope.launch { s.loadLibrary() } }) { Text("歌单加载失败，重试") }
                        !s.libraryListsReady || s.account == null -> CircularProgressIndicator(Modifier.size(28.dp))
                        destinations.isEmpty() -> Label("还没有自建歌单", muted = true)
                        else -> Label("没有匹配的歌单", muted = true)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().clip(RoundedCornerShape(18.dp)),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(visible, key = { it.id }) { list ->
                        val pending = target.pending == list.id
                        val failed = target.failed == list.id
                        Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHighest).artHover(list.sleeve)
                            .clickable(enabled = target.pending == null, onClickLabel = if (failed) "重新收藏" else "收藏到${list.name}") {
                                scope.launch { s.addToPlaylist(target, list) }
                            }.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Artwork(list.sleeve, Modifier.size(46.dp), radius = 7.dp, onPalette = listPalette(list.sleeve))
                            Column(Modifier.weight(1f)) {
                                Label(list.name, MaterialTheme.typography.titleSmall, maxLines = 2)
                                if (failed) Label("收藏失败，点按重试", MaterialTheme.typography.bodySmall, color = colors.error)
                                else Label("${list.trackCount} 首", MaterialTheme.typography.bodySmall, muted = true)
                            }
                            if (pending) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else Symbol(Glyph.Add, Modifier.size(20.dp), colors.onSurfaceVariant)
                        }
                    }
                }
            }
            TextButton(onClick = { s.startPlaylist(target) }, enabled = target.pending == null && s.account != null,
                modifier = Modifier.align(Alignment.Start).padding(vertical = 4.dp).heightIn(min = 48.dp)) {
                Symbol(Glyph.Add, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("新建歌单")
            }
        }
    }
    if (compact) ModalBottomSheet(onDismissRequest = close, scrimColor = Color.Black.copy(alpha = .46f),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { HoverHost(s, content) }
    else Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 480.dp).fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            color = colors.surfaceContainerHigh) { HoverHost(s, content) }
    }
}

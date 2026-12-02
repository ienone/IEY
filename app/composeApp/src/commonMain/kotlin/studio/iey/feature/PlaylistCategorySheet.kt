@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.iey.data.PlaylistTag
import studio.iey.navigation.PlaylistDiscovery

@Composable
internal fun PlaylistCategorySheet(
    browse: PlaylistDiscovery,
    groups: Map<String, List<PlaylistTag>>,
    reduced: Boolean,
    close: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val window = LocalWindowInfo.current.containerDpSize
    val scope = rememberCoroutineScope()
    val select: (String) -> Unit = { name -> browse.filter(name); close() }
    ModalBottomSheet(onDismissRequest = close, sheetMaxWidth = 560.dp,
        containerColor = colors.surfaceContainerLow, contentColor = colors.onSurface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().heightIn(max = window.height * .76f)
            .testTag("discovery-categories").semantics { paneTitle = "歌单分类" }) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val all = browse.category == "全部"
                Column(Modifier.weight(1f)) {
                    Text("歌单分类", style = MaterialTheme.typography.headlineMedium)
                    Text("当前 · " + if (all) "全部歌单" else browse.category, style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant)
                }
                if (all) Action(Glyph.Close, "关闭分类", close, ActionTone.Ghost, size = 48.dp, iconSize = 20.dp)
                else TextButton(onClick = { select("全部") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("恢复全部") }
            }
            if (groups.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    when {
                        browse.tagsFailed -> StatusLine("分类加载失败") { scope.launch { browse.loadTags() } }
                        browse.tags == null -> CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
                        else -> Text("暂无可选分类")
                    }
                }
            } else {
                CategoryDirectory(groups, browse.category, reduced, select)
            }
        }
    }
}

@Composable
private fun CategoryDirectory(
    groups: Map<String, List<PlaylistTag>>,
    selected: String,
    reduced: Boolean,
    select: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sections = remember(groups) { groups.entries.toList() }
    val start = sections.indexOfFirst { (_, tags) -> tags.any { it.name == selected } }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val active by remember(list, sections) { derivedStateOf { list.firstVisibleItemIndex.coerceIn(sections.indices) } }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tabs: @Composable () -> Unit = {
            sections.forEachIndexed { index, (group, _) ->
                Tab(selected = index == active, onClick = {
                    scope.launch { if (reduced) list.scrollToItem(index) else list.animateScrollToItem(index) }
                }, selectedContentColor = colors.primary, unselectedContentColor = colors.onSurfaceVariant) {
                    Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Text(group, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        if (maxWidth >= 58.dp * LocalDensity.current.fontScale * sections.size) {
            PrimaryTabRow(active, containerColor = Color.Transparent, tabs = tabs)
        } else {
            PrimaryScrollableTabRow(active, edgePadding = 12.dp, minTabWidth = 64.dp * LocalDensity.current.fontScale,
                containerColor = Color.Transparent, tabs = tabs)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewport = maxHeight
        LazyColumn(state = list, modifier = Modifier.fillMaxWidth().selectableGroup()) {
            itemsIndexed(sections, key = { _, section -> section.key }) { index, (group, tags) ->
                // Leave room to align even the last section with its navigation tab.
                val section = if (index == sections.lastIndex) Modifier.heightIn(min = viewport) else Modifier
                Column(section.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(group, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        Text(tags.size.toString(), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(10.dp))
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val columns = (maxWidth / (94.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, 5)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.chunked(columns).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    row.forEach { tag ->
                                        val chosen = tag.name == selected
                                        Surface(selected = chosen, onClick = { select(tag.name) },
                                            modifier = Modifier.weight(1f).testTag("playlist-tag-${tag.name}"),
                                            shape = RoundedCornerShape(14.dp), color = if (chosen) colors.primary else colors.surfaceContainerHighest,
                                            contentColor = if (chosen) colors.onPrimary else colors.onSurface) {
                                            Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 6.dp),
                                                contentAlignment = Alignment.Center) {
                                                Text(tag.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

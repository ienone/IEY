@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import studio.iey.data.*
import studio.iey.navigation.Feed
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

private enum class PlaylistOrder(val label: String) {
    Original("默认顺序"), Tracks("曲目最多"), Name("名称顺序")
}

@Composable
internal fun SharedTransitionScope.SavedPlaylistsPage(s: PlayerState, t: IeyDensityTokens, inset: Dp) {
    val lists = s.orderedPlaylists
    val owner = s.account?.id
    var category by rememberSaveable(owner) { mutableStateOf<PlaylistKind?>(null) }
    var order by rememberSaveable(owner) { mutableStateOf(PlaylistOrder.Original) }
    var editing by rememberSaveable(owner) { mutableStateOf(false) }
    val inputFilter = rememberListFilter(owner)
    val needle = inputFilter.value.text.trim()
    val counts = remember(lists) { lists.groupingBy { it.libraryKind }.eachCount() }
    val results = remember(lists, category, needle, order) {
        val filtered = lists.filter { playlist ->
            (category == null || playlist.libraryKind == category) && (needle.isEmpty() ||
                playlist.name.contains(needle, ignoreCase = true) || playlist.creatorName.orEmpty().contains(needle, ignoreCase = true))
        }
        when (order) {
            PlaylistOrder.Original -> filtered
            PlaylistOrder.Tracks -> filtered.sortedByDescending { it.trackCount }
            PlaylistOrder.Name -> filtered.sortedBy { it.name.lowercase() }
        }
    }
    val compact = t.size == SizeClass.Compact
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val short = maxHeight < 280.dp
        val inline = short && maxWidth >= 600.dp * LocalDensity.current.fontScale
        @Composable fun Categories() {
            FlowRow(Modifier.padding(vertical = if (short) 0.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null, PlaylistKind.Created, PlaylistKind.Saved).forEach { kind ->
                    val name = when (kind) { null -> "全部"; PlaylistKind.Created -> "自建"; PlaylistKind.Saved -> "收藏" }
                    val count = if (kind == null) lists.size else counts[kind] ?: 0
                    FilterChip(selected = category == kind, onClick = { category = kind },
                        label = { Text("$name  $count") }, shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.secondaryContainer),
                        modifier = Modifier.testTag("playlist-kind-" + (kind?.name ?: "all")))
                }
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editing) {
                    ListFilter(inputFilter, Modifier.weight(1f).testTag("playlist-filter"),
                        "查找歌单或创建者", "结束查找") { editing = false }
                } else {
                    DetailBack(s)
                    Label("我的歌单", if (compact || short) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.weight(1f), maxLines = 2)
                }
                if (inline) Categories()
                if (s.repository is PlaylistEditor && !editing) {
                    if (compact || short) Action(Glyph.Add, "新建歌单", { s.startPlaylist() }, ActionTone.Primary, size = 48.dp)
                    else Button(onClick = { s.startPlaylist() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Symbol(Glyph.Add, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("新建歌单")
                    }
                }
                if (lists.isNotEmpty() && !editing) {
                    if (compact || short) Action(Glyph.Search, "查找我的歌单", { editing = true }, ActionTone.Tonal, size = 48.dp)
                    else FilledTonalButton(onClick = { editing = true }, modifier = Modifier.heightIn(min = 48.dp)
                        .semantics { contentDescription = "查找我的歌单" }) {
                        Symbol(Glyph.Search, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("查找歌单")
                    }
                }
                if (lists.size > 1) SortMenu(order, PlaylistOrder.entries, PlaylistOrder::label, { order = it }) { open ->
                    val label = "排序方式，" + order.label
                    if (compact || short || editing) Action(Glyph.Sort, label, open, ActionTone.Surface, size = 48.dp)
                    else TextButton(onClick = open, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label }) {
                        Symbol(Glyph.Sort, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("排序")
                    }
                }
            }
            if (!inline && lists.isNotEmpty()) Categories()
            if (results.isNotEmpty()) {
                val minimum = playlistMinimumWidth(compact)
                val gap = PlaylistGap
                val columns = if (short) 1 else ((this@BoxWithConstraints.maxWidth + gap) / (minimum + gap)).toInt().coerceAtLeast(1)
                key(category, needle, order) {
                    LazyColumn(Modifier.fillMaxSize().testTag("saved-playlist-grid"),
                        verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 16.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = inset + t.gutter)) {
                        items(results.gridRows(columns), key = { it.first().id.toString() }) { row ->
                            TileRow(row, columns, gap) { _, item, cell ->
                                PlaylistTile(item, s, cell.testTag("saved-playlist-${item.id}"), short)
                            }
                        }
                    }
                }
            } else Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    s.nickname == null && s.repository is QrLoginRepository -> Button(onClick = s::requestLogin) { Text("登录后查看歌单") }
                    needle.isNotEmpty() -> Label("没有找到相关歌单", MaterialTheme.typography.titleMedium)
                    else -> StatusLine(s.feedStatus[Feed.Lists] ?: when (category) {
                        PlaylistKind.Created -> "还没有自建歌单"
                        PlaylistKind.Saved -> "还没有收藏歌单"
                        null -> "还没有歌单"
                    }) { s.retryFeed(Feed.Lists) }
                }
            }
        }
    }
}

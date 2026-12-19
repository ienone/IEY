@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import studio.iey.theme.SizeClass
import studio.iey.data.PlaylistSummary
import studio.iey.data.PlaylistTag
import studio.iey.navigation.*
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun SharedTransitionScope.PlaylistDiscoveryPage(s: PlayerState, t: IeyDensityTokens, inset: Dp, browse: PlaylistDiscovery) {
    val recommendedScroll = rememberLazyGridState()
    val cs = MaterialTheme.colorScheme
    var picker by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(browse) { browse.loadTags() }
    val groups = remember(browse.tags, browse.featured) {
        browse.tags.orEmpty().filter { !browse.featured || it.featured }.groupBy(PlaylistTag::group)
            .mapValues { (_, tags) -> tags.sortedByDescending(PlaylistTag::hot) }
    }
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val split = maxWidth >= 740.dp * scale
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailBack(s)
                Label("歌单广场", MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
                if (!split && !browse.recommended) {
                    val category = browse.category
                    TextButton(onClick = { picker = true }, modifier = Modifier
                        .semantics { contentDescription = "选择歌单分类，$category" }) {
                        Text(if (category == "全部") "全部分类" else category, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Symbol(Glyph.Down, Modifier.size(18.dp))
                    }
                }
            }
            ConnectedButtonGroup(listOf("推荐", "热门", "精品"),
                if (browse.recommended) 0 else if (browse.featured) 2 else 1,
                Modifier.widthIn(max = 420.dp).fillMaxWidth()) { index ->
                browse.recommended = index == 0
                if (!browse.recommended) browse.filter(featured = index == 2)
            }
            if (browse.recommended) {
                if (s.playlists.isEmpty()) StatusLine(s.playlistsStatus) { s.playlistsRetry++ }
                else PlazaGrid(s, t, inset, recommendedScroll, s.playlists, "recommended-results")
                return@Column
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (split) {
                    Column(Modifier.width(226.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(bottom = inset + t.gutter)) {
                        DiscoveryCategories(browse, groups, s.reduced) { browse.filter(it) }
                    }
                }
                Column(Modifier.weight(1f)) {
                    val category = browse.category
                    if (split) Label(if (category == "全部") "全部歌单" else category, MaterialTheme.typography.headlineSmall)
                    val page = browse.results
                    val scope = rememberCoroutineScope()
                    key(page) {
                        PlazaGrid(s, t, inset, browse.scroll, page.items, "discovery-results") {
                            if (!page.complete || page.items.isEmpty()) item(key = "footer-${page.offset}", span = { GridItemSpan(maxLineSpan) }) {
                                LaunchedEffect(page.offset) { if (!page.failed && !page.complete) page.loadMore() }
                                Box(Modifier.fillMaxWidth().heightIn(min = 64.dp), contentAlignment = Alignment.Center) {
                                    when {
                                        page.failed -> StatusLine("歌单加载失败") { scope.launch { page.loadMore() } }
                                        page.complete -> Label("这个分类暂时没有歌单", muted = true)
                                        page.items.isEmpty() -> LoadingMark()
                                        else -> BusyIndicator(Modifier.size(26.dp), color = cs.primary, strokeWidth = 3.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (picker && !split) PlaylistCategorySheet(browse, groups, s.reduced, close = { picker = false })
    }
}

@Composable
private fun SharedTransitionScope.PlazaGrid(
    s: PlayerState, t: IeyDensityTokens, inset: Dp, scroll: LazyGridState,
    lists: List<PlaylistSummary>, tag: String, footer: LazyGridScope.() -> Unit = {},
) {
    LazyVerticalGrid(GridCells.Adaptive(playlistMinimumWidth(t.size == SizeClass.Compact)),
        state = scroll, modifier = Modifier.fillMaxSize().testTag(tag),
        contentPadding = PaddingValues(top = 8.dp, bottom = inset + t.gutter),
        horizontalArrangement = Arrangement.spacedBy(PlaylistGap), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(lists, key = { it.id.toString() }, contentType = { "sleeve" }) {
            PlaylistTile(it, s, Modifier.fillMaxWidth().testTag("browse-playlist-${it.id}"))
        }
        footer()
    }
}

@Composable
private fun DiscoveryCategories(browse: PlaylistDiscovery, groups: Map<String, List<PlaylistTag>>, reduced: Boolean, select: (String) -> Unit) {
    val tags = browse.tags
    var expanded by rememberSaveable(tags == null, browse.featured) {
        mutableStateOf(tags?.firstOrNull { it.name == browse.category }?.group ?: groups.keys.firstOrNull())
    }
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().testTag("discovery-categories"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label("歌单分类", MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp, bottom = 4.dp))
        val all = browse.category == "全部"
        Surface(shape = RoundedCornerShape(18.dp), color = if (all) cs.primaryContainer else cs.surfaceContainer) {
            Row(Modifier.fillMaxWidth().selectable(all, role = Role.RadioButton, onClick = { select("全部") })
                .heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Symbol(Glyph.Discover, Modifier.size(20.dp))
                Label("全部歌单", MaterialTheme.typography.titleSmall)
            }
        }
        if (tags == null) {
            if (browse.tagsFailed) StatusLine("分类加载失败") { scope.launch { browse.loadTags() } }
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
        }
        for ((group, choices) in groups) {
            val open = expanded == group
            val chosen = choices.any { it.name == browse.category }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(if (open) cs.surfaceContainerHighest else cs.surfaceContainer)) {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = if (open) null else group }
                    .semantics { stateDescription = if (open) "已展开" else "已收起" }
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Label(group, MaterialTheme.typography.titleSmall, color = if (chosen) cs.primary else cs.onSurface)
                    Symbol(Glyph.Down, Modifier.size(16.dp).rotate(if (open) 180f else 0f), cs.onSurfaceVariant)
                }
                val content: @Composable () -> Unit = {
                    FlowRow(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        choices.forEach { tag ->
                            FilterChip(selected = browse.category == tag.name, onClick = { select(tag.name) },
                                label = { Text(tag.name) }, modifier = Modifier.testTag("playlist-tag-${tag.name}"))
                        }
                    }
                }
                if (reduced) { if (open) content() }
                else AnimatedVisibility(open, enter = expandVertically(MaterialTheme.motionScheme.fastSpatialSpec()),
                    exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec())) { content() }
            }
        }
    }
}

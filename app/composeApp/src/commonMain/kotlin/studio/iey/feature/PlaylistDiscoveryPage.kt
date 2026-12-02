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
import studio.iey.data.PlaylistSummary
import studio.iey.navigation.*
import studio.iey.theme.IeyDensityTokens

@Composable
internal fun SharedTransitionScope.PlaylistDiscoveryPage(s: PlayerState, t: IeyDensityTokens, inset: Dp) {
    val browse = s.discovery
    val cs = MaterialTheme.colorScheme
    var picker by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(browse) { browse.loadTags() }
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize().padding(horizontal = t.gutter)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val split = maxWidth >= 740.dp * scale
        val stackFilters = maxWidth < 325.dp * scale
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = if (split) 16.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(Glyph.Back, "返回", s::pop, ActionTone.Surface, size = 48.dp)
                Label("歌单广场", MaterialTheme.typography.headlineLarge)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (split) {
                    Column(Modifier.width(226.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(bottom = inset + t.gutter)) {
                        DiscoveryCategories(browse, s.reduced, sheet = false) { browse.filter(it) }
                    }
                }
                Column(Modifier.weight(1f)) {
                    val category = browse.category
                    val choose: @Composable () -> Unit = {
                        if (split) Label(if (category == "全部") "全部歌单" else category, MaterialTheme.typography.headlineSmall)
                        else OutlinedButton(onClick = { picker = true }, modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = "选择歌单分类，$category" }, contentPadding = PaddingValues(horizontal = 14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.onSurface)) {
                            Text(if (category == "全部") "全部分类" else category)
                            Spacer(Modifier.width(6.dp))
                            Symbol(Glyph.Down, Modifier.size(16.dp))
                        }
                    }
                    val sort: @Composable () -> Unit = {
                        Box(Modifier.widthIn(max = 172.dp * scale).fillMaxWidth()) {
                            ConnectedButtonGroup(listOf("热门", "精品"), if (browse.featured) 1 else 0) { browse.filter(featured = it == 1) }
                        }
                    }
                    if (stackFilters) Column { choose(); sort() }
                    else Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) { choose(); sort() }
                    val page = browse.results
                    val scope = rememberCoroutineScope()
                    key(page) {
                        LazyVerticalGrid(GridCells.Adaptive((if (split) 168.dp else 140.dp) * scale),
                            state = browse.scroll, modifier = Modifier.fillMaxSize().testTag("discovery-results"),
                            contentPadding = PaddingValues(top = 8.dp, bottom = inset + t.gutter),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(page.items, key = { it.id.toString() }, contentType = { "sleeve" }) {
                                DiscoverySleeve(s, it)
                            }
                            if (!page.complete || page.items.isEmpty()) item(key = "footer-${page.offset}", span = { GridItemSpan(maxLineSpan) }) {
                                LaunchedEffect(page.offset) { if (!page.failed && !page.complete) page.loadMore() }
                                Box(Modifier.fillMaxWidth().heightIn(min = 64.dp), contentAlignment = Alignment.Center) {
                                    when {
                                        page.failed -> StatusLine("歌单加载失败") { scope.launch { page.loadMore() } }
                                        page.complete -> Label("这个分类暂时没有歌单", muted = true)
                                        else -> CircularProgressIndicator(Modifier.size(26.dp), color = cs.primary, strokeWidth = 3.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (picker && !split) ModalBottomSheet(onDismissRequest = { picker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                DiscoveryCategories(browse, s.reduced, sheet = true) { browse.filter(it); picker = false }
            }
        }
    }
}

@Composable
private fun DiscoveryCategories(browse: PlaylistDiscovery, reduced: Boolean, sheet: Boolean, select: (String) -> Unit) {
    val tags = browse.tags
    val groups = remember(tags, browse.featured) {
        tags.orEmpty().filter { !browse.featured || it.featured }.groupBy { it.group }
            .mapValues { (_, values) -> values.sortedByDescending { it.hot } }
    }
    var expanded by rememberSaveable(tags == null, browse.featured) {
        mutableStateOf(tags?.firstOrNull { it.name == browse.category }?.group ?: groups.keys.firstOrNull())
    }
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().testTag("discovery-categories"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label("歌单分类", if (sheet) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 12.dp, bottom = if (sheet) 12.dp else 4.dp))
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

@Composable
private fun SharedTransitionScope.DiscoverySleeve(s: PlayerState, list: PlaylistSummary) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { s.openPlaylist(list) }
        .testTag("browse-playlist-${list.id}")) {
        Artwork(list.sleeve, sharedArt("cover${list.id}").fillMaxWidth().aspectRatio(1f), radius = 14.dp, decodePixels = 512)
        Label(list.name, MaterialTheme.typography.titleMedium, maxLines = 2,
            modifier = sharedArt("title${list.id}").padding(start = 5.dp, end = 5.dp, top = 8.dp))
        Label(listOfNotNull("${list.trackCount} 首", list.creatorName?.takeIf(String::isNotBlank)).joinToString(" · "),
            MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = 5.dp, end = 5.dp, top = 3.dp, bottom = 5.dp))
    }
}

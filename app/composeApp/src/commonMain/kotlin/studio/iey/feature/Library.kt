@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.feature

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

private enum class LibrarySource(val label: String, val icon: Glyph, val route: String, val tag: String) {
    Cloud("云盘", Glyph.Storage, "cloud", "library-cloud"),
    Device("本地音乐", Glyph.Library, "device", "library-device"),
    Stats("听歌统计", Glyph.Stats, "stats", "listener-stats");

    fun open(s: PlayerState) {
        if (this == Cloud && s.isGuest) s.requestLogin() else s.open(route)
    }
}

@Composable
internal fun SharedTransitionScope.LibraryCollections(s: PlayerState, needsLogin: Boolean) {
    val sources = buildList {
        if (s.repository is TrackCollections) add(LibrarySource.Cloud)
        if (s.deviceMusic != null) add(LibrarySource.Device)
        add(LibrarySource.Stats)
    }
    val shortcuts = LocalMobileUi.current && !LocalSpaciousWindow.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (!shortcuts && maxWidth >= 660.dp * scale) {
                val left = (maxWidth - 24.dp) * .44f
                // The details set the row height, including loading and empty states.
                SourcePanel(s, sources, needsLogin, Modifier.padding(start = left + 24.dp))
                Box(Modifier.matchParentSize()) {
                    val card = Modifier.width(left).fillMaxHeight()
                    if (needsLogin) LibraryLogin(s, card) else FavoriteCoverCard(s, card)
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (needsLogin) LibraryLogin(s, Modifier.fillMaxWidth()) else FavoriteCollection(s)
                if (shortcuts) LibraryShortcuts(s, sources) else SourcePanel(s, sources, needsLogin)
            }
        }
        if (!needsLogin) PlaylistIndex(s)
    }
}

@Composable
private fun LibraryLogin(s: PlayerState, modifier: Modifier) {
    LoginCover(s, modifier.testTag("listener-cover"), "我的音乐空间", "同步喜欢的音乐和歌单",
        tools = !LocalGlobalSearchVisible.current || !LocalNavigationRailVisible.current)
}

@Composable
private fun LibraryShortcuts(s: PlayerState, sources: List<LibrarySource>) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.widthIn(max = 540.dp).fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(24.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        sources.forEach { source ->
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(colors.surfaceContainerHigh)
                .testTag(source.tag).clickable(role = Role.Button) { source.open(s) }.padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                Symbol(source.icon, Modifier.size(24.dp), colors.primary)
                Text(source.label, color = colors.onSurface, style = MaterialTheme.typography.labelLarge,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SourcePanel(s: PlayerState, sources: List<LibrarySource>, needsLogin: Boolean, modifier: Modifier = Modifier) {
    var selected by rememberSaveable(s.accountGeneration) { mutableStateOf(LibrarySource.Stats.name) }
    val source = sources.firstOrNull { it.name == selected && !(needsLogin && it == LibrarySource.Cloud) } ?: LibrarySource.Stats
    Surface(modifier.fillMaxWidth().heightIn(min = 252.dp), shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sources.size > 1) ConnectedButtonGroup(sources.map { it.label }, sources.indexOf(source),
                    Modifier.weight(1f), tag = "library-source") {
                    val next = sources[it]
                    if (next == LibrarySource.Cloud && needsLogin) s.requestLogin() else selected = next.name
                }
                else Label(source.label, MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Action(Glyph.Forward, "打开${source.label}", { source.open(s) }, ActionTone.Ghost,
                    modifier = Modifier.testTag(source.tag))
            }
            when (source) {
                LibrarySource.Cloud -> CloudPreview(s)
                LibrarySource.Device -> DevicePreview(s)
                LibrarySource.Stats -> {
                    LaunchedEffect(s, s.date, s.feedVersion(Feed.Stats)) { s.loadStats() }
                    ListeningWeek(s, compact = true)
                }
            }
        }
    }
}

@Composable
private fun CloudPreview(s: PlayerState) {
    val owner = s.account?.id
    if (owner == null) {
        StatusLine(s.feedStatus[Feed.Account] ?: "账号读取失败") { s.retryFeed(Feed.Account) }
        return
    }
    var retry by remember(owner) { mutableIntStateOf(0) }
    var cloud by remember(owner, retry) { mutableStateOf<CloudContents?>(null) }
    var failed by remember(owner, retry) { mutableStateOf(false) }
    LaunchedEffect(owner, retry) {
        request({ s.cloudContents(owner) }, { cloud = it }, { failed = true })
    }
    val data = cloud
    when {
        failed -> StatusLine("云盘读取失败") { retry++ }
        data == null -> LoadingLine("正在读取云盘")
        else -> {
            val space = data.used?.let { "已用 " + storageLabel(it) + (data.capacity?.let { total -> " / " + storageLabel(total) } ?: "") }
            PreviewTracks(s, data.tracks, "cloud", space, "云盘里还没有歌曲")
        }
    }
}

@Composable
private fun DevicePreview(s: PlayerState) {
    val source = s.deviceMusic ?: return
    DeviceTracks(source) { songs, status, retry ->
        if (status != null) StatusLine(status, retry = retry)
        else {
            val seconds = remember(songs) { songs.sumOf { it.durationMs } / 1000 }
            PreviewTracks(s, songs, "device", seconds.takeIf { it > 0 }?.let(::listeningDuration), "还没有本地音乐",
                LocalImportMusic.current)
        }
    }
}

@Composable
private fun PreviewTracks(s: PlayerState, songs: List<TrackSummary>, route: String, detail: String?, empty: String, add: (() -> Unit)? = null) {
    val count = if (songs.isEmpty()) empty else "${songs.size} 首"
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(listOfNotNull(count, detail).joinToString("　"), MaterialTheme.typography.bodyMedium,
            muted = true, modifier = Modifier.weight(1f))
        if (add != null) TextButton(onClick = add) { Text("添加音乐") }
    }
    repeat(minOf(3, songs.size)) { index ->
        CompactTrackRow(s, songs, index, route, Modifier.clip(RoundedCornerShape(12.dp)), duration = true, titleLines = 1)
    }
}

@Composable
private fun FavoriteCoverCard(s: PlayerState, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val songs = s.favorites.toList()
    val covers = remember(songs) {
        songs.asSequence().filter { !it.coverUrl.isNullOrBlank() }.map { it.sleeve }.distinctBy { it.sampleKey }.toList()
    }
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 112.dp, bottomEnd = 28.dp, bottomStart = 64.dp)
    BoxWithConstraints(modifier.testTag("library-favorite-hero").clip(shape).background(colors.primaryContainer)
        .artClickable(covers.firstOrNull()) { s.open("liked") }) {
        val strip = minOf(maxWidth * .43f, maxHeight * .55f)
        val title = if (maxWidth - strip - 58.dp >= 100.dp * LocalDensity.current.fontScale)
            MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall
        FavoriteCoverList(covers, Modifier.align(Alignment.CenterEnd).padding(end = 26.dp).width(strip).fillMaxHeight())
        Column(Modifier.align(Alignment.CenterStart).padding(start = 28.dp, end = strip + 30.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Symbol(Glyph.Heart, Modifier.size(18.dp), colors.onPrimaryContainer, filled = true)
                if (s.likedCount > 0) Label("${s.likedCount} 首", MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
            }
            Label("我喜欢的音乐", title.copy(fontWeight = FontWeight.Black), color = colors.onPrimaryContainer, maxLines = 2)
            if (songs.isNotEmpty()) {
                SectionPlay(s, songs, "liked", "我喜欢的音乐", size = 56.dp,
                    modifier = Modifier.padding(top = 12.dp).testTag("library-favorite-play"))
            } else Label(s.feedStatus[Feed.Likes] ?: "收藏的歌曲会出现在这里",
                MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer, maxLines = 2)
        }
    }
}

@Composable
private fun FavoriteCoverList(covers: List<Sleeve>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.onPrimaryContainer
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val frame = maxWidth
        if (covers.isEmpty()) {
            Symbol(Glyph.Heart, Modifier.size(frame * .48f), ink, filled = true)
            return@BoxWithConstraints
        }
        // Start between neighbouring frames while keeping the first and last reachable.
        val start = if (covers.size >= 3) 1 else 0
        val scroll = key(start) { rememberLazyListState(initialFirstVisibleItemIndex = start) }
        LazyColumn(Modifier.width(frame).fillMaxHeight().testTag("library-favorite-covers"),
            state = scroll, contentPadding = PaddingValues(vertical = (maxHeight - frame) / 2),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            flingBehavior = rememberSnapFlingBehavior(scroll, snapPosition = SnapPosition.Center)) {
            items(covers.size, key = { covers[it].sampleKey }) { index ->
                Artwork(covers[index], Modifier.size(frame), radius = 18.dp, listTint = index == 0)
            }
        }
    }
}

@Composable
private fun FavoriteCollection(s: PlayerState) {
    val colors = MaterialTheme.colorScheme
    val songs = s.favorites.toList()
    val covers = remember(songs) {
        songs.asSequence().filter { !it.coverUrl.isNullOrBlank() }.distinctBy { it.sleeve.sampleKey }.take(4).toList()
    }
    val shape = RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp, topEnd = 120.dp, bottomEnd = 120.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val art = minOf(maxWidth * .40f, 188.dp, (maxWidth - 104.dp - 60.dp * scale).coerceAtLeast(64.dp))
        val roomy = maxWidth - art >= 245.dp * scale
        val interactions = remember { MutableInteractionSource() }
        val pressed by interactions.collectIsPressedAsState()
        val hovered by interactions.collectIsHoveredAsState()
        val tilt = animateFloatAsState(if (pressed) -5f else if (hovered) 4f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
        Row(Modifier.fillMaxWidth().clip(shape).background(colors.primary)
            .artClickable(covers.firstOrNull()?.sleeve, interactions = interactions) { s.open("liked") }
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Symbol(Glyph.Heart, Modifier.size(14.dp), colors.onPrimary, filled = true)
                    if (s.likedCount > 0) Label("${s.likedCount} 首", MaterialTheme.typography.labelLarge, color = colors.onPrimary)
                }
                val title = if (roomy) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge
                Label("我喜欢的音乐", title.copy(fontWeight = FontWeight.Bold), color = colors.onPrimary, maxLines = 2)
                if (songs.isNotEmpty()) {
                    CollectionPlayback(s, songs, "liked", "我喜欢的音乐", shuffle = null,
                        tag = "library-favorite-play", colors = ButtonDefaults.buttonColors(
                            containerColor = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer))
                } else Label(s.feedStatus[Feed.Likes] ?: "收藏的歌曲会出现在这里",
                    MaterialTheme.typography.bodySmall, color = colors.onPrimary, maxLines = 2)
            }
            Box(Modifier.size(art).graphicsLayer { rotationZ = tilt.value }
                .clip(MaterialShapes.Clover4Leaf.toShape()).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
                when {
                    covers.isEmpty() -> Symbol(Glyph.Heart, Modifier.fillMaxSize(.42f), colors.onPrimaryContainer, filled = true)
                    covers.size == 1 -> Artwork(covers.first().sleeve, Modifier.fillMaxSize(), radius = 0.dp, listTint = true)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        // Fill both halves even when a small collection has only two or three distinct sleeves.
                        val leftCount = covers.size / 2
                        listOf(covers.take(leftCount), covers.drop(leftCount)).forEach { half ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                half.forEach { track -> Artwork(track.sleeve, Modifier.fillMaxWidth().weight(1f), radius = 0.dp,
                                    listTint = track == covers.first()) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.PlaylistIndex(s: PlayerState) {
    PlaylistShelf(s, s.orderedPlaylists, "我的歌单", "userplaylists", "library-playlists", "library-list", maxSide = 160.dp) {
        StatusLine(s.feedStatus[Feed.Lists] ?: "还没有歌单") { s.retryFeed(Feed.Lists) }
    }
}

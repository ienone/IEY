package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PageVisit
import studio.iey.navigation.request
import studio.iey.theme.*

internal enum class TrackOrder(val label: String) {
    Original("原始顺序"), Title("按歌名"), Artist("按歌手"), Album("按专辑"), Duration("按时长")
}

internal fun playlistView(tracks: List<TrackSummary>, query: String, order: TrackOrder): List<TrackSummary> {
    val needle = query.trim()
    val songs = if (needle.isEmpty()) tracks else tracks.filter { it.matchesQuery(needle) }
    // Normalize once per song. Artist labels can join several names and sorting
    // otherwise rebuilds both labels for every comparison.
    fun byText(field: (TrackSummary) -> String) =
        songs.map { field(it).lowercase() to it }.sortedBy { it.first }.map { it.second }
    return when (order) {
        TrackOrder.Original -> songs
        TrackOrder.Title -> byText { it.name }
        TrackOrder.Artist -> byText { it.artist }
        TrackOrder.Album -> byText { it.album }
        TrackOrder.Duration -> songs.sortedBy { it.durationMs }
    }
}

@Composable
internal fun filteredTracks(tracks: List<TrackSummary>, query: String, order: TrackOrder): List<TrackSummary>? {
    if (query.isBlank() && order == TrackOrder.Original) return tracks
    if (tracks.size <= PageVisit.Playlist.PageSize) return remember(tracks, query, order) {
        playlistView(tracks, query, order)
    }
    // A different query gets its own result slot, even if the previous sort is still running.
    val result = remember(tracks, query, order) { mutableStateOf<List<TrackSummary>?>(null) }
    LaunchedEffect(result) {
        result.value = withContext(Dispatchers.Default) { playlistView(tracks, query, order) }
    }
    return result.value
}

@Composable
internal fun SharedTransitionScope.PlaylistDetailPage(s: PlayerState, t: IeyDensityTokens, visit: PageVisit.Playlist, inset: Dp) {
    key(visit) {
        val id = visit.playlistId
        val source = "playlist/$id"
        val pageSize = PageVisit.Playlist.PageSize
        var tools by rememberSaveable(id.toString()) { mutableStateOf(false) }
        val inputFilter = rememberListFilter(id.toString())
        var order by rememberSaveable(id.toString()) { mutableStateOf(TrackOrder.Original) }
        val query = inputFilter.value.text
        val filtered = query.isNotBlank() || order != TrackOrder.Original
        val wanted = visit.wanted
        var retry by remember { mutableIntStateOf(0) }
        var status by remember { mutableStateOf("正在加载歌单") }
        var shuffleAt by remember { mutableStateOf<Int?>(null) }
        var editor by remember { mutableStateOf<PlaylistDetail?>(null) }
        editor?.let { PlaylistManager(s, it) { editor = null } }
        val current = s.track?.id
        LaunchedEffect(wanted, retry, current, shuffleAt, visit.revision, filtered) {
            val revision = s.previewRevision
            var list = visit.detail
            val detailRevision = visit.revision
            while (list == null || list.tracks.size < list.totalTracks) {
                val offset = list?.tracks?.size ?: 0
                val preparingShuffle = shuffleAt != null && shuffleAt == s.selectionVersion
                val visiblePage = offset < wanted
                // Older repositories may only expose membership through successive pages.
                val findTrack = current != null && list?.trackIds == null && list?.tracks?.none { it.id == current } != false
                if (!visiblePage && !preparingShuffle && !findTrack && !filtered) break
                status = when {
                    preparingShuffle -> "正在准备随机播放"
                    filtered -> "正在加载全部曲目"
                    visiblePage -> "正在加载歌单"
                    else -> ""
                }
                var fetched: PlaylistDetail? = null
                val limit = if (preparingShuffle || filtered || !visiblePage) 500 else (wanted - offset).coerceAtMost(500)
                request({ s.playlistPage(id, list, offset, limit) },
                    { fetched = it }, {})
                ensureActive()
                if (visit.revision != detailRevision) return@LaunchedEffect
                val page = fetched
                if (page == null) {
                    status = "歌单加载失败"
                    return@LaunchedEffect
                }
                if (page.tracks.isEmpty() && offset < page.totalTracks) {
                    status = "曲目加载失败"
                    return@LaunchedEffect
                }
                list = if (list == null) page else list.copy(totalTracks = page.totalTracks, tracks = list.tracks + page.tracks)
                if (offset == 0) s.cachePlaylist(page, revision)
                visit.detail = list
            }
            if (shuffleAt != null && shuffleAt == s.selectionVersion) {
                s.startShuffled(list?.tracks.orEmpty(), source)
            }
            shuffleAt = null
            status = ""
        }

        val list = visit.detail
        val entry = list?.summary ?: s.playlistPreview?.takeIf { it.id == id }
        val tracks = list?.tracks.orEmpty()
        // Publishing a partial sort makes a tapped row start a truncated queue.
        // On failure the downloaded subset remains usable alongside the retry action.
        val incomplete = list != null && tracks.size < list.totalTracks
        val partialFailure = filtered && incomplete && status.endsWith("失败")
        val result = when {
            !filtered -> remember(tracks, wanted) { tracks.subList(0, minOf(wanted, tracks.size)) }
            incomplete && !partialFailure -> null
            else -> filteredTracks(tracks, query, order)
        }
        val visible = result.orEmpty()
        val rowSource = if (filtered) "playlist-view/$id/${order.name}/${query.trim()}" else source
        val contains = if (filtered) s.queueSource == rowSource && visible.any { it.id == current } else remember(list, current) {
            current != null && (list?.trackIds?.contains(current) ?: tracks.any { it.id == current })
        }
        val savedScroll = rememberLazyListState()
        // A single loading row must not clamp the saved position of a long filtered list.
        val scroll = if (result != null) savedScroll else remember {
            LazyListState(minOf(savedScroll.firstVisibleItemIndex, 1))
        }
        var previousView by remember { mutableStateOf(rowSource) }
        // Keep the filter and its results together above the phone keyboard.
        val keyboardOpen = tools && WindowInsets.ime.getBottom(LocalDensity.current) > 0
        LaunchedEffect(rowSource, keyboardOpen, scroll) {
            if (visit.locate == null) {
                if (keyboardOpen) scroll.requestScrollToItem(1)
                else if (previousView != rowSource && savedScroll.firstVisibleItemIndex > 0)
                    savedScroll.requestScrollToItem(1)
            }
            previousView = rowSource
        }
        val locateInset = with(LocalDensity.current) { 64.dp.roundToPx() }
        LaunchedEffect(visit.locate, list, visible.size, filtered) {
            val target = visit.locate ?: return@LaunchedEffect
            if (filtered) { inputFilter.value = TextFieldValue(); order = TrackOrder.Original; return@LaunchedEffect }
            val position = s.currentSourceIndex
            val index = when {
                s.queueSource != source || current != target || position < 0 -> null
                list?.trackIds != null -> position.takeIf { list.trackIds.getOrNull(it) == target }
                position >= (list?.totalTracks ?: 0) -> null
                position >= visible.size || visible[position].id == target -> position
                else -> null
            } ?: list?.trackIds?.indexOf(target) ?: visible.indexOfFirst { it.id == target }
            if (index in visible.indices) {
                scroll.scrollToItem(index + 2, -locateInset)
                visit.locate = null
            } else if (list != null && visible.size < list.totalTracks && (list.trackIds == null || index >= 0)) {
                val targetPage = if (index >= 0) index + 1 else visible.size + 500
                visit.wanted = minOf(list.totalTracks, maxOf(visit.wanted, targetPage))
            } else if (list != null) visit.locate = null
        }
        val pinned by remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }
        val hasNext = !filtered && list != null && visible.size < list.totalTracks
        LaunchedEffect(visible.size, hasNext, status) {
            if (hasNext && status.isEmpty()) {
                snapshotFlow { scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.first { it >= visible.size - 3 }
                visit.wanted += pageSize
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gutter = t.gutter
            val line = Modifier.widthIn(max = t.maxContent).fillMaxWidth()
            val wide = minOf(t.maxContent, maxWidth) - gutter * 2 >= 840.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val cover = entry?.let { Sleeve(it.id, list?.coverUrl ?: it.coverUrl) }
            val sampled = cover?.let(s::trackPalette) ?: entry?.let { s.trackPalette(it.sleeve) }
            val colors = collectionColors(sampled, s.dark)
            SurfaceTheme(colors) {
                LazyColumn(Modifier.fillMaxSize().background(colors.surface).collectionInset(colors, pinned).testTag("playlist-scroll"), state = scroll,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(bottom = gutter + inset)) {
                    item(key = "header") {
                        if (entry == null) HeaderBack(s)
                        else PlaylistHeader(s, entry, list, t, colors, playing = contains && s.playing,
                            resume = contains, shuffleBusy = shuffleAt != null, filtered = filtered,
                            ready = !filtered || (visible.isNotEmpty() && tracks.size == list?.totalTracks),
                            play = {
                                if (contains) s.togglePlayback()
                                else if (visible.isNotEmpty()) {
                                    s.play(visible.first(), if (filtered) visible else tracks, rowSource)
                                    s.expansionTarget = 1f
                                }
                            },
                            shuffle = { if (filtered) s.startShuffled(visible, rowSource) else shuffleAt = s.selectionVersion })
                    }
                    if (list != null) stickyHeader(key = "index") {
                        val cs = MaterialTheme.colorScheme
                        Column(Modifier.fillMaxWidth().background(cs.surface), horizontalAlignment = Alignment.CenterHorizontally) {
                            Row((if (pinned) Modifier.fillMaxWidth() else line).background(cs.surface).heightIn(min = 56.dp)
                                .padding(start = if (pinned && !LocalToolbarNavigation.current) DetailBackInset else gutter, end = gutter), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (pinned) DetailBack(s)
                                Label(if (pinned) list.summary.name else "曲目", MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.weight(1f))
                                val count = when {
                                    filtered && incomplete -> "已加载 ${tracks.size} / ${list.totalTracks} 首"
                                    filtered && result != null -> "${visible.size} / ${list.totalTracks} 首"
                                    else -> "${list.totalTracks} 首"
                                }
                                Label(count,
                                    MaterialTheme.typography.labelLarge, muted = true)
                                if (s.repository is PlaylistManagement && s.ownsPlaylist(list.summary) && !list.summary.isLikedPlaylist)
                                    TextButton(onClick = { editor = list }) { Text("管理") }
                                Action(if (tools) Glyph.Close else Glyph.Search, if (tools) "退出歌单查找" else "歌单内查找和排序", {
                                    tools = !tools
                                    if (!tools) { inputFilter.value = TextFieldValue(); order = TrackOrder.Original }
                                }, ActionTone.Ghost, size = 48.dp)
                            }
                            if (tools) {
                                Row(line.padding(horizontal = gutter, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ListFilter(inputFilter, Modifier.weight(1f).testTag("playlist-filter"), "歌名、歌手或专辑")
                                    SortMenu(order, TrackOrder.entries, TrackOrder::label, { order = it }) { open ->
                                        FilledTonalButton(onClick = open) { Text(order.label); Symbol(Glyph.Down) }
                                    }
                                }
                            }
                        }
                    }
                    if (partialFailure) item("retry-filter") {
                        StatusLine(status) { retry++ }
                    }
                    itemsIndexed(visible, key = { index, song -> "$index/${song.id}" }, contentType = { _, _ -> "song" }) { index, song ->
                        Box(line.padding(horizontal = gutter, vertical = 1.dp)) {
                            TrackRow(index, s, t, if (filtered) visible else tracks, rowSource, index == 0,
                                index == (if (filtered) visible.lastIndex else list?.totalTracks?.minus(1)),
                                wideColumns = wide, titleColumnWeight = .49f, ordinal = index + 1)
                        }
                    }
                    item(key = "footer-${visible.size}") {
                        Box(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp), contentAlignment = Alignment.Center) {
                            when {
                                list == null && status == "正在加载歌单" -> LoadingTracks(status)
                                partialFailure -> Unit
                                status.isNotEmpty() -> StatusLine(status) { retry++ }
                                result == null -> LoadingTracks("正在整理曲目")
                                hasNext -> TextButton(onClick = { visit.wanted += pageSize }) { Text("加载更多曲目") }
                                filtered && visible.isEmpty() -> Label("没有匹配的曲目", muted = true)
                                tracks.isEmpty() -> Label("这张歌单还没有曲目", muted = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.PlaylistHeader(s: PlayerState, entry: PlaylistSummary, list: PlaylistDetail?,
    t: IeyDensityTokens, colors: ColorScheme, playing: Boolean, resume: Boolean, shuffleBusy: Boolean, filtered: Boolean, ready: Boolean, play: () -> Unit, shuffle: () -> Unit) {
    val sleeve = Sleeve(entry.id, list?.coverUrl ?: entry.coverUrl)
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 540.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = if (compact) (maxWidth * .31f).coerceAtMost(136.dp) else (maxWidth * .23f).coerceIn(130.dp, 164.dp)
            val cover: @Composable () -> Unit = {
                Artwork(sleeve, sharedArt("cover${entry.id}").size(side).testTag("playlist-cover"), radius = 18.dp,
                    decodePixels = 640, previewUrl = s.playlistPreview?.takeIf { it.id == entry.id }?.coverUrl,
                    sampleFallback = false, onPalette = { s.cacheTrackPalette(sleeve, it) })
            }
            val heading: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.name, sharedArt("title${entry.id}").testTag("playlist-title"),
                        style = (if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
                            .copy(fontWeight = FontWeight.SemiBold), color = colors.onSurface)
                    list?.creatorName?.takeIf { it.isNotBlank() }?.let { curator ->
                        Label("$curator 创建", MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2)
                    }
                }
            }
            val actions: @Composable () -> Unit = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    if (list?.tracks?.isNotEmpty() == true) {
                        Button(onClick = play, enabled = ready || resume, modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = if (playing) "暂停歌单" else "播放歌单" },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)) {
                            Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(22.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (playing) "暂停" else if (resume) "继续播放" else if (filtered) "播放结果" else "播放全部")
                        }
                        FilledTonalIconButton(onClick = shuffle, enabled = ready && !shuffleBusy, modifier = Modifier.size(48.dp)
                            .semantics { contentDescription = "随机播放" },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = colors.tertiaryContainer,
                                contentColor = colors.onTertiaryContainer)) {
                            if (shuffleBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Symbol(Glyph.Shuffle, Modifier.size(22.dp))
                        }
                    }
                    if (list != null && !s.ownsPlaylist(entry)) {
                        val saved = s.isPlaylistSaved(entry)
                        val busy = s.changingPlaylist == entry.id
                        val label = if (saved) "取消收藏歌单" else "收藏歌单"
                        ControlHint(label) {
                            OutlinedIconButton(onClick = { scope.launch { s.savePlaylist(entry, !saved) } }, enabled = !busy,
                                modifier = Modifier.size(48.dp).testTag("save-playlist").semantics {
                                    contentDescription = label
                                    stateDescription = if (saved) "已收藏" else "未收藏"
                                }) {
                                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Symbol(Glyph.Bookmark, Modifier.size(22.dp), filled = saved)
                            }
                        }
                    }
                    if (s.libraryPlaylists.any { it.id == entry.id }) {
                        val pinned = s.pinned(entry.id)
                        Action(if (pinned) Glyph.Unpin else Glyph.Pin, if (pinned) "取消固定到首页" else "固定到首页",
                            { s.togglePin(entry.id) }, ActionTone.Ghost, size = 48.dp)
                    }
                    MusicLinkButton(s, MusicLinkKind.Playlist, entry.id, entry.name, colors.onSurface)
                }
            }
            val description = list?.description?.trim().orEmpty()
            CollectionHero(s, t, colors, cover, actions) {
                heading()
                if (description.isNotEmpty()) PlaylistDescription(description, colors)
            }
    }
}

@Composable
internal fun collectionColors(sampled: AmbientPalette?, dark: Boolean): ColorScheme =
    sampled?.let { paletteScheme(it, dark) } ?: MaterialTheme.colorScheme

private fun collectionBrush(colors: ColorScheme) = Brush.horizontalGradient(listOf(
    colors.secondaryContainer, lerp(colors.surfaceContainer, colors.secondaryContainer, .38f), colors.surfaceContainer
))

@Composable
internal fun Modifier.collectionInset(colors: ColorScheme, pinned: Boolean = false): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    val top = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    if (top.asPaddingValues().calculateTopPadding() == 0.dp) return this
    return (if (pinned) background(surface) else background(collectionBrush(colors)))
        .windowInsetsPadding(top).background(surface)
}

@Composable
internal fun CollectionHero(s: PlayerState, tokens: IeyDensityTokens, colors: ColorScheme,
    art: @Composable () -> Unit, actions: @Composable () -> Unit, content: @Composable () -> Unit) {
    val joined = LocalMobileUi.current && !LocalToolbarNavigation.current
    val rounded = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
    val lower = androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)
    val paint = Modifier.background(colors.surfaceContainer).background(collectionBrush(colors))
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)
        .then(if (joined) Modifier.clip(lower).then(paint) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally) {
        HeaderBack(s)
        Column(Modifier.widthIn(max = tokens.maxContent).fillMaxWidth()
            .padding(horizontal = if (joined) 0.dp else tokens.gutter)) {
            BoxWithConstraints(Modifier.fillMaxWidth()
                .then(if (joined) Modifier else Modifier.clip(rounded).then(paint))) {
                val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val narrow = width < 580.dp
                val split = width >= 820.dp
                Column(Modifier.padding(if (narrow) 14.dp else 22.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(if (narrow) 14.dp else 24.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        art()
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            content()
                            if (!narrow && !split) actions()
                        }
                        if (split) Box(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * .38f)) { actions() }
                    }
                    if (narrow) {
                        Spacer(Modifier.height(14.dp))
                        actions()
                    }
                }
            }
        }
    }
}

internal val LocalToolbarNavigation = staticCompositionLocalOf { false }

@Composable
internal fun DetailBack(s: PlayerState) {
    if (LocalToolbarNavigation.current) return
    Action(Glyph.Back, "返回", s::pop, ActionTone.Ghost, size = DetailBackSize)
}

@Composable
internal fun HeaderBack(s: PlayerState) {
    if (LocalToolbarNavigation.current) {
        Spacer(Modifier.height(20.dp))
        return
    }
    Box(Modifier.fillMaxWidth().padding(start = DetailBackInset, top = DetailBackInset, bottom = DetailBackInset)) {
        DetailBack(s)
    }
}

@Composable
private fun PlaylistDescription(description: String, colors: ColorScheme) {
    var expanded by remember(description) { mutableStateOf(false) }
    var clipped by remember(description) { mutableStateOf(false) }
    Text(description, Modifier.padding(top = 8.dp).testTag("playlist-description"), color = colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 2,
        overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
    if (clipped || expanded) TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(if (expanded) "收起简介" else "展开简介", color = colors.primary)
    }
}

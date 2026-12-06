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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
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
        RestoreList("playlist-view/$id", inputFilter) { sort, show -> order = sort; tools = show }
        val query = inputFilter.value.text
        val filtered = query.isNotBlank() || order != TrackOrder.Original
        val wanted = visit.wanted
        var retry by remember { mutableIntStateOf(0) }
        var status by remember { mutableStateOf("正在加载歌单") }
        var shuffleAt by remember { mutableStateOf<Int?>(null) }
        var editor by remember { mutableStateOf<PlaylistDetail?>(null) }
        editor?.let { PlaylistManager(s, it) { editor = null } }
        val current = s.track?.id
        LaunchedEffect(wanted, retry, shuffleAt, visit.revision, filtered) {
            val revision = s.previewRevision
            var list = visit.detail
            val detailRevision = visit.revision
            while (list == null || list.tracks.size < list.totalTracks) {
                val offset = list?.tracks?.size ?: 0
                val preparingShuffle = shuffleAt != null && shuffleAt == s.selectionVersion
                val visiblePage = offset < wanted
                if (!visiblePage && !preparingShuffle && !filtered) break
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
        val songCount = if (filtered) visible.size else list?.totalTracks ?: 0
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
        LaunchedEffect(visit.locate, visit.restoreSource, list, result, rowSource) {
            val target = visit.locate ?: return@LaunchedEffect
            if (visit.restoreSource != null || result == null) return@LaunchedEffect
            if (filtered) {
                val index = visit.sourceIndex.takeIf { visible.getOrNull(it)?.id == target }
                    ?: visible.indexOfFirst { it.id == target }
                if (index >= 0) scroll.scrollToItem(index + 2)
                visit.locate = null
                return@LaunchedEffect
            }
            val position = s.currentSourceIndex
            val index = when {
                s.queueSource != source || current != target || position < 0 -> null
                list?.trackIds != null -> position.takeIf { list.trackIds.getOrNull(it) == target }
                position >= (list?.totalTracks ?: 0) -> null
                position >= visible.size || visible[position].id == target -> position
                else -> null
            } ?: list?.trackIds?.indexOf(target) ?: visible.indexOfFirst { it.id == target }
            if (index in visible.indices) {
                scroll.scrollToItem(index + 2)
                visit.locate = null
            } else if (list != null && visible.size < list.totalTracks && (list.trackIds == null || index >= 0)) {
                val targetPage = if (index >= 0) index + 1 else visible.size + 500
                visit.wanted = minOf(list.totalTracks, maxOf(visit.wanted, targetPage))
            } else if (list != null) visit.locate = null
        }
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
                val count = when {
                    list == null -> ""
                    filtered && incomplete -> "已加载 ${tracks.size} / ${list.totalTracks} 首"
                    filtered && result != null -> "${visible.size} / ${list.totalTracks} 首"
                    else -> "${list.totalTracks} 首"
                }
                val showCount = maxWidth >= 420.dp * LocalDensity.current.fontScale
                CollectionFrame(s, t, scroll, cover, entry?.name.orEmpty(), filtering = tools, actions = { progress ->
                    if (list != null) {
                        if (showCount && progress > .8f && !filtered)
                            Label(count, MaterialTheme.typography.labelLarge, muted = true)
                        if (s.repository is PlaylistManagement && s.ownsPlaylist(list.summary) && !list.summary.isLikedPlaylist)
                            TextButton(onClick = { editor = list }) { Text("管理") }
                        Action(if (tools) Glyph.Close else Glyph.Search, if (tools) "退出歌单查找" else "歌单内查找和排序", {
                            tools = !tools
                            if (!tools) { inputFilter.value = TextFieldValue(); order = TrackOrder.Original }
                        }, ActionTone.Ghost, size = 48.dp)
                    }
                }) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (tools) {
                            val tint = lerp(colors.surfaceContainer, colors.secondaryContainer, .48f)
                            Box(Modifier.fillMaxWidth().background(tint), contentAlignment = Alignment.Center) {
                                Row(line.padding(horizontal = gutter, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ListFilter(inputFilter, Modifier.weight(1f).testTag("playlist-filter"), "歌名、歌手或专辑")
                                    SortMenu(order, TrackOrder.entries, TrackOrder::label, { order = it }) { open ->
                                        FilledTonalButton(onClick = open) { Text(order.label); Symbol(Glyph.Down) }
                                    }
                                }
                            }
                        }
                        LazyColumn(Modifier.fillMaxSize().testTag("playlist-scroll"), state = scroll,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            contentPadding = PaddingValues(bottom = gutter + inset)) {
                            item(key = "header") {
                                if (entry != null) PlaylistHeader(s, entry, list, t, colors,
                                    songs = if (filtered) visible else tracks, source = rowSource, shuffleBusy = shuffleAt != null, filtered = filtered,
                                    ready = !filtered || (visible.isNotEmpty() && tracks.size == list?.totalTracks),
                                    shuffle = if (songCount < 2) null else ({
                                        if (filtered) s.startShuffled(visible, rowSource)
                                        else shuffleAt = s.selectionVersion
                                    }))
                            }
                            if (list != null) item(key = "index") {
                                Row(line.heightIn(min = 56.dp).padding(horizontal = gutter),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Label("曲目", MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                    Label(count, MaterialTheme.typography.labelLarge, muted = true)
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
    }
}

@Composable
private fun SharedTransitionScope.PlaylistHeader(s: PlayerState, entry: PlaylistSummary, list: PlaylistDetail?,
    t: IeyDensityTokens, colors: ColorScheme, songs: List<TrackSummary>, source: String,
    shuffleBusy: Boolean, filtered: Boolean, ready: Boolean, shuffle: (() -> Unit)?) {
    val sleeve = Sleeve(entry.id, list?.coverUrl ?: entry.coverUrl)
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 540.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = if (compact) (maxWidth * .31f).coerceAtMost(136.dp) else (maxWidth * .23f).coerceIn(130.dp, 164.dp)
            val cover: @Composable () -> Unit = {
                Artwork(sleeve, LocalDock.current.origin(sharedArt("cover${entry.id}").size(side).testTag("playlist-cover")), radius = 18.dp,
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
            val canSave = list != null && !s.ownsPlaylist(entry)
            val canPin = s.libraryPlaylists.any { it.id == entry.id }
            val actions: @Composable (Dp) -> Unit = { width ->
                if (list?.tracks?.isNotEmpty() == true) {
                    CollectionPlayback(s, songs, source, "歌单", shuffle,
                        filtered = filtered, ready = ready, shuffleBusy = shuffleBusy,
                        available = width - 56.dp * listOf(canSave, canPin).count { it })
                }
                if (canSave) {
                    val saved = s.isPlaylistSaved(entry)
                    val busy = s.changingPlaylist == entry.id
                    val label = if (saved) "取消收藏歌单" else "收藏歌单"
                    BookmarkAction(label, saved, busy, Modifier.testTag("save-playlist")) {
                        scope.launch { s.savePlaylist(entry, !saved) }
                    }
                }
                if (canPin) {
                    val pinned = s.pinned(entry.id)
                    Action(if (pinned) Glyph.Unpin else Glyph.Pin, if (pinned) "取消固定到首页" else "固定到首页",
                        { s.togglePin(entry.id) }, ActionTone.Ghost, size = 48.dp)
                }
                MusicLinkButton(s, MusicLinkKind.Playlist, entry.id, entry.name, colors.onSurface)
            }
            val description = list?.description?.trim().orEmpty()
            CollectionHero(t, colors, cover, actions) {
                heading()
                if (description.isNotEmpty()) DescriptionPreview(
                    title = "歌单简介", text = description, maxLines = 2,
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).testTag("playlist-description"),
                )
            }
    }
}

@Composable
internal fun collectionColors(sampled: AmbientPalette?, dark: Boolean): ColorScheme =
    sampled?.let { paletteScheme(it, dark) } ?: MaterialTheme.colorScheme

internal fun collectionBrush(colors: ColorScheme) = Brush.horizontalGradient(listOf(
    colors.secondaryContainer, lerp(colors.surfaceContainer, colors.secondaryContainer, .38f), colors.surfaceContainer
))

@Composable
internal fun CollectionActions(spread: Boolean, content: @Composable (Dp) -> Unit) {
    BoxWithConstraints(if (spread) Modifier.widthIn(max = 400.dp).fillMaxWidth() else Modifier) {
        val available = maxWidth - if (LocalMusicLinks.current == null) 0.dp else 56.dp
        FlowRow(
            modifier = (if (spread) Modifier.fillMaxWidth() else Modifier).testTag("collection-actions"),
            horizontalArrangement = if (spread) Arrangement.SpaceEvenly else Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { content(available) }
    }
}

@Composable
internal fun CollectionHero(tokens: IeyDensityTokens, colors: ColorScheme,
    art: @Composable () -> Unit, actions: @Composable (Dp) -> Unit, content: @Composable () -> Unit) {
    val joined = LocalMobileUi.current && !LocalToolbarNavigation.current
    val rounded = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
    val lower = androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)
    val paint = Modifier.background(colors.surfaceContainer).background(collectionBrush(colors))
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)
        .then(if (joined) Modifier.clip(lower).then(paint) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally) {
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
                            if (!narrow && !split) CollectionActions(false, actions)
                        }
                        if (split) Box(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * .38f)) { CollectionActions(false, actions) }
                    }
                    if (narrow) {
                        Spacer(Modifier.height(14.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CollectionActions(true, actions) }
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

@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.feature

import androidx.compose.foundation.indication
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.carousel.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun TonalGroup(
    modifier: Modifier = Modifier,
    segmented: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    shape: Shape = MaterialTheme.shapes.extraLarge,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = shape,
        color =
            if (segmented) MaterialTheme.colorScheme.surface.copy(alpha = .65f)
            else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

@Composable
internal fun StatusLine(text: String, loading: @Composable (String) -> Unit = { LoadingLine(it) }, retry: () -> Unit) {
    if (text.startsWith("正在")) {
        loading(text)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(text, muted = true)
        if (text.endsWith("失败")) TextButton(onClick = retry) { Text("重试") }
    }
}

private const val NewSongPreviewSize = 8

@Composable
internal fun SharedTransitionScope.RecommendationsPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp, songs: Boolean) {
    val compact = t.size == SizeClass.Compact
    val scope = rememberCoroutineScope()
    if (songs) LaunchedEffect(s, s.date, s.accountGeneration) { s.loadNewSongs() }
    val scroll = rememberLazyListState()
    // Mount the shared covers together, then fill the viewport on the next frame.
    // Restoring a scrolled page needs all its positions immediately.
    var previewOnly by remember {
        mutableStateOf(songs && !s.reduced && scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0)
    }
    if (previewOnly && s.newSongs.isNotEmpty()) LaunchedEffect(Unit) {
        withFrameNanos { previewOnly = false }
    }
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize()) {
        val width = maxWidth - t.gutter * 2
        val songColumns = songColumns(width)
        LazyColumn(
            state = scroll,
            contentPadding = PaddingValues(start = t.gutter, end = t.gutter,
                top = if (compact) 12.dp else 16.dp, bottom = t.gutter + dockInset),
            verticalArrangement = Arrangement.spacedBy(if (songs) 0.dp else 16.dp),
        ) {
            item {
                Box(Modifier.padding(bottom = if (songs) 13.dp else 0.dp)) {
                    PageTitle(if (songs) "推荐新歌" else "推荐歌单", s)
                }
            }
            if (songs) {
                newSongRows(this@RecommendationsPage, s, t, songColumns, deferTail = previewOnly) {
                    scope.launch { s.loadNewSongs() }
                }
            } else {
                val lists = s.playlists
                if (lists.isEmpty()) item { StatusLine(s.playlistsStatus) { s.playlistsRetry++ } }
                val gap = 14.dp
                val columns = ((width + gap) / (182.dp + gap)).toInt().coerceIn(2, 6)
                val used = minOf(columns, lists.size.coerceAtLeast(1))
                val available = (width - gap * (used - 1)) / used
                val tileWidth = if (used < columns - 1) available.coerceAtMost(256.dp) else available
                items((lists.size + used - 1) / used) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (i in row * used until minOf((row + 1) * used, lists.size)) {
                            PlaylistTile(lists[i], s, Modifier.width(tileWidth))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.PlaylistTile(
    list: PlaylistSummary,
    s: PlayerState,
    modifier: Modifier,
) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).artClickable(list.sleeve) {
            s.openPlaylist(list)
        }
    ) {
        Artwork(
            list.sleeve,
            sharedArt("cover${list.id}")
                .fillMaxWidth()
                .aspectRatio(1f)
                .testTag("playlist-art-${list.id}"), listTint = true,
        )
        Label(
            list.name,
            MaterialTheme.typography.labelLarge,
            modifier = sharedArt("title${list.id}").fillMaxWidth().padding(top = 6.dp).testTag("playlist-title-${list.id}"),
            maxLines = 2,
        )
        Label(
            "${list.trackCount} 首",
            MaterialTheme.typography.bodySmall,
            muted = true,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
internal fun SharedTransitionScope.DiscoverPage(s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(s, s.date, s.accountGeneration) { s.loadCharts() }
    // Fetch while the listener browses the chart. Only compose the rows on scroll.
    LaunchedEffect(s, s.date, s.accountGeneration) { s.loadNewSongs() }
    val compact = t.size == SizeClass.Compact
    val showSearch = compact && LocalWindowDragArea.current == null
    val scroll = rememberLazyListState()
    // Restoring a scrolled list needs its full item set on the first measure.
    val enteringTab = s.pageMotion == PageMotion.NextTab || s.pageMotion == PageMotion.PreviousTab
    val atTop = remember(scroll) { scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset == 0 }
    val stage = rememberShelfStage(enteringTab && atTop && !s.reduced, waitForChart = !compact)
    BoxWithConstraints(Modifier.widthIn(max = t.maxContent).fillMaxSize()) {
        val columns = songColumns(maxWidth - t.gutter * 2)
        val gap = if (compact) 12.dp else 16.dp
        LazyColumn(
            Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(start = t.gutter, end = t.gutter, top = gap, bottom = t.gutter + dockInset),
        ) {
            if (showSearch) item("search") {
                Box(Modifier.padding(bottom = gap)) { SearchHeader(s, true, sharedArt("search-surface")) }
            }
            if (!compact) item("title") {
                Label("发现", MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(bottom = gap))
            }
            item("charts") {
                Column(Modifier.padding(bottom = gap), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("官方排行榜", if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
                    if (s.charts.isEmpty()) StatusLine(s.feedStatus[Feed.Charts] ?: "暂无榜单", loading = {
                        ChartSkeleton(withTabs = true)
                    }) { scope.launch { s.loadCharts() } }
                    else ChartCountdown(s, compact)
                }
            }
            if (stage >= 1) item("playlists") {
                val navigation = rememberShelfNavigation(s.playlists.size, s.reduced)
                Column(Modifier.padding(bottom = gap), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("推荐歌单") { s.open("playlists") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!compact) navigation.Arrows("推荐歌单")
                            FilledTonalButton(onClick = { s.open("browse-playlists") },
                                modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                                Symbol(Glyph.Discover, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("歌单广场")
                            }
                        }
                    }
                    if (s.playlists.isEmpty()) StatusLine(s.playlistsStatus, loading = { label ->
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            if (maxWidth < 540.dp) LoadingCarousel(label, shelfCoverWidth(maxWidth), shelfCoverWidth(maxWidth) + 48.dp)
                            else LoadingCarousel(label, 290.dp, 180.dp)
                        }
                    }) { s.playlistsRetry++ }
                    else RecommendedSleeves(s, navigation, compact)
                }
            }
            if (stage >= 2) {
                item("songs") { SectionTitle("推荐新歌") { s.open("new") } }
                newSongRows(this@DiscoverPage, s, t, columns, limit = NewSongPreviewSize) {
                    scope.launch { s.loadNewSongs() }
                }
            }
        }
    }
}

@Composable
private fun songColumns(width: Dp) = if (width >= 640.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 1

private fun LazyListScope.newSongRows(
    shared: SharedTransitionScope, s: PlayerState, t: IeyDensityTokens, columns: Int,
    limit: Int = Int.MAX_VALUE, deferTail: Boolean = false, retry: () -> Unit,
) {
    val tracks = s.newSongs
    val count = minOf(limit, tracks.size)
    if (count == 0) item {
        StatusLine(s.feedStatus[Feed.NewSongs] ?: "暂无新歌", loading = { LoadingTracks(it) }, retry = retry)
    }
    val mounted = if (deferTail) minOf(count, NewSongPreviewSize) else count
    items((mounted + columns - 1) / columns) { row ->
        Row(Modifier.padding(top = if (row == 0) 0.dp else 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(columns) { column ->
                val index = row * columns + column
                if (index >= count) Spacer(Modifier.weight(1f))
                else {
                    val track = tracks[index]
                    val transition = if (index < NewSongPreviewSize) {
                        shared.sharedArt("new-song-${track.id}")
                    } else Modifier
                    Box(Modifier.weight(1f).then(transition)) {
                        TrackRow(index, s, t, tracks, "new", row == 0, row == (count - 1) / columns, segmented = true)
                    }
                }
            }
        }
    }
}

private fun shelfCoverWidth(width: Dp) = ((width - 28.dp) / 2.15f).coerceIn(112.dp, 192.dp)

@Composable
private fun SharedTransitionScope.RecommendedSleeves(s: PlayerState, navigation: ShelfNavigation, compact: Boolean) {
    val lists = s.playlists
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 540.dp && (compact || LocalMobileUi.current)
        if (narrow) {
            val shelf = rememberLazyListState()
            val side = shelfCoverWidth(maxWidth)
            LazyRow(Modifier.fillMaxWidth().testTag("discover-sleeves"), state = shelf,
                flingBehavior = rememberSnapFlingBehavior(shelf, snapPosition = SnapPosition.Start),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(lists, key = { it.id.toString() }) { list ->
                    PlaylistTile(list, s, Modifier.width(side).testTag("shelf-playlist-${list.id}"))
                }
            }
            return@BoxWithConstraints
        }
        HorizontalMultiBrowseCarousel(
            state = navigation.state, preferredItemWidth = 290.dp,
            modifier = Modifier.fillMaxWidth().height(180.dp).testTag("discover-sleeves"),
            itemSpacing = 8.dp, minSmallItemWidth = 54.dp, maxSmallItemWidth = 86.dp,
        ) { index ->
            val list = lists[index]
            val info = carouselItemDrawInfo
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val fullWidth = maxWidth
                val shape = RoundedCornerShape(20.dp)
                Box(navigation.item(index).fillMaxSize().visibleCarouselItem { info.maskRect }.clip(shape)
                    .artClickable(list.sleeve) { s.openPlaylist(list) }
                    .semantics { contentDescription = list.name }) {
                    // Only the selected sleeve travels. Its overlay must own the visible
                    // bounds and rounded clip, even while detached from the carousel.
                    val flight = if (s.playlistPreview?.id == list.id) sharedArt("cover${list.id}") else Modifier
                    Box(flight.fillMaxSize().clip(shape).testTag("playlist-art-${list.id}")) {
                        Artwork(
                            list.sleeve,
                            Modifier.align(Alignment.Center).wrapContentSize(unbounded = true)
                                .requiredSize(fullWidth, 180.dp),
                            radius = 0.dp,
                            captionPalette = s.artworkPalette(list.sleeve),
                            onPalette = { s.cacheTrackPalette(list.sleeve, it) },
                        )
                    }
                    Column(Modifier.align(Alignment.BottomCenter).wrapContentWidth(unbounded = true).requiredWidth(fullWidth)
                        .graphicsLayer {
                            alpha = ((info.maskRect.width - 148.dp.toPx()) / 52.dp.toPx()).coerceIn(0f, 1f)
                        }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Label(list.name, MaterialTheme.typography.titleSmall, color = Color.White,
                            maxLines = 2)
                        Label("${list.trackCount} 首", MaterialTheme.typography.labelMedium, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartCountdown(s: PlayerState, compact: Boolean) {
    val charts = s.charts
    var selectedId by rememberSaveable { mutableStateOf(charts.first().playlist.id.toString()) }
    val selected = charts.firstOrNull { it.playlist.id.toString() == selectedId } ?: charts.first()
    ChartTabs(s, selected, compact) { selectedId = it.playlist.id.toString() }
    var attempt by remember(selected) { mutableIntStateOf(0) }
    LaunchedEffect(selected, attempt) { selected.load(s.repository) }
    Crossfade(selected, animationSpec = if (s.reduced) snap() else MaterialTheme.motionScheme.fastEffectsSpec()) { chart ->
        val preview = chart.preview
        when {
            chart.failed -> StatusLine("榜单曲目加载失败") { attempt++ }
            preview == null -> ChartSkeleton(withTabs = false)
            preview.tracks.isEmpty() -> Label("暂无上榜歌曲", muted = true)
            else -> {
                val palette = s.artworkPalette(chart.playlist.sleeve)
                ChartSongs(preview, paletteScheme(palette, s.dark), s)
            }
        }
    }
}

@Composable
private fun ChartTabs(s: PlayerState, selected: OfficialChart, compact: Boolean, select: (OfficialChart) -> Unit) {
    val charts = s.charts
    var hovered by remember { mutableStateOf<ULong?>(null) }
    var focused by remember { mutableStateOf<ULong?>(null) }
    var touch by remember { mutableStateOf(compact) }
    val bounds = remember(charts) { mutableMapOf<ULong, Rect>() }
    val motion = MaterialTheme.motionScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val small = maxWidth < 520.dp
        val showArt = maxWidth >= 330.dp
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) { touch = false; hovered = null }
                false
            }
            .pointerInput(bounds, charts) {
                awaitPointerEventScope {
                    // Re-layout during the spring should not pick another tab under a stationary mouse.
                    var last: androidx.compose.ui.geometry.Offset? = null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = event.changes.firstOrNull() ?: continue
                        if (pointer.type == PointerType.Touch && event.type == PointerEventType.Press) {
                            touch = true
                            hovered = null
                            last = null
                        } else if (pointer.type == PointerType.Mouse) {
                            when (event.type) {
                                PointerEventType.Exit -> { hovered = null; last = null }
                                PointerEventType.Enter, PointerEventType.Move -> if (pointer.position != last) {
                                    touch = false
                                    hovered = bounds.entries.firstOrNull { it.value.contains(pointer.position) }?.key
                                    last = pointer.position
                                }
                            }
                        }
                    }
                }
            }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (chart in charts) key(chart.playlist.id) {
                val list = chart.playlist
                val active = chart == selected
                val reveal = list.id == (hovered ?: if (touch) selected.playlist.id else focused)
                val palette = s.artworkPalette(list.sleeve)
                val tones = paletteScheme(palette, s.dark)
                val tabInteractions = rememberWithoutHoverIndication(remember { MutableInteractionSource() })
                val arrowInteractions = rememberWithoutHoverIndication(remember { MutableInteractionSource() })
                val ink by animateColorAsState(when {
                    active -> tones.onTertiary
                    reveal -> tones.onTertiaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }, motion.fastEffectsSpec())
                val corner by animateDpAsState(if (active) 12.dp else 18.dp, motion.fastSpatialSpec())
                val fill by animateColorAsState(when {
                    active -> tones.tertiary
                    reveal -> tones.tertiaryContainer
                    else -> Color.Transparent
                }, motion.fastEffectsSpec())
                val openLabel = "打开${list.name}"
                Row(Modifier.onGloballyPositioned { bounds[list.id] = it.boundsInParent() }
                    .onFocusChanged {
                        if (it.hasFocus) focused = list.id else if (focused == list.id) focused = null
                    }.focusGroup().clip(RoundedCornerShape(corner)).background(fill),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.heightIn(min = 48.dp).testTag("chart-tab-${list.id}")
                        .semantics { customActions = listOf(CustomAccessibilityAction(openLabel) { s.openPlaylist(list); true }) }
                        .selectable(active, interactionSource = tabInteractions, indication = artRipple(list.sleeve), role = Role.Tab) { select(chart) }
                        .padding(start = 12.dp, end = if (small) 6.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 8.dp)) {
                        if (showArt) Artwork(list.sleeve, Modifier.size(if (small) 20.dp else 28.dp).testTag("chart-art-${list.id}"),
                            radius = 6.dp, listTint = true)
                        Label(list.name, MaterialTheme.typography.labelLarge, color = ink)
                    }
                    AnimatedVisibility(reveal,
                        enter = expandHorizontally(motion.fastSpatialSpec(), Alignment.Start) + fadeIn(motion.fastEffectsSpec()),
                        exit = shrinkHorizontally(motion.fastSpatialSpec(), Alignment.Start) + fadeOut(motion.fastEffectsSpec())) {
                        Box(Modifier.height(48.dp).width(if (compact) 48.dp else 36.dp).testTag("chart-open-${list.id}")
                            .clickable(interactionSource = arrowInteractions, indication = null,
                                enabled = reveal, role = Role.Button) { s.openPlaylist(list) }
                            .semantics { contentDescription = openLabel }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(50))
                                .indication(arrowInteractions, ripple(bounded = false, color = ink)),
                                contentAlignment = Alignment.Center) {
                                Symbol(Glyph.Down, Modifier.size(18.dp).rotate(-90f), ink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartSkeleton(withTabs: Boolean) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    val bar = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f)
    Column(Modifier.fillMaxWidth().testTag("chart-loading").progressSemantics().semantics { contentDescription = "正在加载官方排行榜" },
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (withTabs) Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val width = minOf(86.dp, (size.width.toDp() - 18.dp) / 4)
            repeat(4) { block(color, (width + 6.dp) * it, 7.dp, width, 34.dp, 12.dp) }
        }
        ChartPodium(lead = { modifier ->
            BoxWithConstraints(modifier) {
                val art = chartArtSize(maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f))
                Canvas(Modifier.fillMaxWidth().height(art + 24.dp).background(color, chartLeadShape)) {
                    val textWidth = size.width.toDp() - art - 34.dp
                    block(bar, 10.dp, 12.dp, art, art, 22.dp)
                    block(bar, art + 24.dp, art / 2 - 4.dp, textWidth * .8f, 16.dp, 8.dp)
                    block(bar, art + 24.dp, art / 2 + 20.dp, textWidth * .5f, 9.dp, 5.dp)
                }
            }
        }, runners = { modifier, wide, compact ->
            val height = if (wide) 78.dp else 48.dp
            val art = if (wide) 54.dp else 42.dp
            Canvas(modifier.height(height * 2 + 4.dp)) {
                val left = if (compact) 8.dp else 42.dp
                val text = left + art + 12.dp
                repeat(2) { index ->
                    val center = (height + 4.dp) * index + height / 2
                    if (!compact) block(color, 8.dp, center - 7.dp, 22.dp, 14.dp, 7.dp)
                    block(color, left, center - art / 2, art, art, 8.dp)
                    val width = (size.width.toDp() - text - 8.dp) * if (index == 0) .52f else .68f
                    block(color, text, center - 6.dp, width, 12.dp, 6.dp)
                }
            }
        })
    }
}

private val chartLeadShape = RoundedCornerShape(24.dp, 42.dp, 24.dp, 24.dp)

private fun chartArtSize(width: Dp) = (width * if (width < 420.dp) .36f else .43f).coerceIn(84.dp, 212.dp)

@Composable
private fun ChartPodium(showRunners: Boolean = true, lead: @Composable (Modifier) -> Unit,
    runners: @Composable (modifier: Modifier, wide: Boolean, compact: Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val textWidth = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (textWidth >= 720.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            lead(Modifier.weight(1.22f))
            if (showRunners) runners(Modifier.weight(1f), true, false)
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lead(Modifier.fillMaxWidth())
            if (showRunners) runners(Modifier.fillMaxWidth(), false, textWidth < 310.dp)
        }
    }
}

@Composable
private fun ChartSongs(chart: ChartPreview, tones: ColorScheme, s: PlayerState) {
    val source = "playlist/${chart.playlist.id}"
    val first = chart.tracks.first()
    ChartPodium(showRunners = chart.tracks.size > 1, lead = { modifier ->
        SongActions(s, first, modifier) { menu ->
            ChartLead(s, first, source, s.isCurrentRow(0, chart.tracks, source), tones, Modifier.testTag("chart-song-${chart.playlist.id}-${first.id}"), menu) {
                s.selectSong(0, chart.tracks, source)
            }
        }
    }, runners = { modifier, wide, compact ->
        Column(modifier, verticalArrangement = Arrangement.Center) {
            chart.tracks.subList(1, minOf(3, chart.tracks.size)).forEachIndexed { index, track ->
                if (index != 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                val current = s.isCurrentRow(index + 1, chart.tracks, source)
                val playing = current && s.playing && s.queueSource == source
                SongActions(s, track) { menu ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .artCombinedClickable(track.sleeve, onClickLabel = (if (playing) "暂停" else "播放") + track.name,
                            onLongClick = menu) {
                            s.selectSong(index + 1, chart.tracks, source)
                        }
                        .testTag("chart-song-${chart.playlist.id}-${track.id}")
                        .padding(horizontal = 8.dp, vertical = if (wide) 12.dp else 2.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!compact) Label("0${index + 2}", MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Light),
                            color = tones.primary)
                        Box(Modifier.size(if (wide) 54.dp else 42.dp), contentAlignment = Alignment.BottomEnd) {
                            SongCover(s, track.sleeve, Modifier.fillMaxSize().padding(end = 5.dp, bottom = 2.dp), source, current = current)
                            if (compact) {
                                Badge(Modifier.align(Alignment.BottomStart), containerColor = tones.primaryContainer,
                                    contentColor = tones.onPrimaryContainer) { Text("${index + 2}") }
                            }
                            if (current) TrackSignal(s.playing, s.reduced)
                        }
                        SongCaption(track, Modifier.weight(1f), current, MaterialTheme.typography.titleMedium, maxLines = 2)
                        SongActionButton(track, menu)
                    }
                }
            }
        }
    })
}

@Composable
private fun ChartLead(s: PlayerState, track: TrackSummary, source: String, current: Boolean, tones: ColorScheme,
    modifier: Modifier, openMenu: () -> Unit, play: () -> Unit) {
    val playing = current && s.playing && s.queueSource == source
    val action = if (playing) "暂停" else "播放"
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val small = maxWidth < 420.dp * scale
        val art = chartArtSize(maxWidth / scale)
        Row(Modifier.fillMaxWidth().clip(chartLeadShape).background(tones.primaryContainer)
            .artCombinedClickable(track.sleeve, onClickLabel = "$action${track.name}", onLongClick = openMenu, onClick = play)
            .padding(start = 10.dp, end = if (small) 14.dp else 20.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (small) 12.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(art), contentAlignment = Alignment.BottomStart) {
                SongCover(s, track.sleeve, Modifier.fillMaxSize().padding(start = 8.dp, bottom = 8.dp), source, current = current)
                if (current) Box(Modifier.align(Alignment.BottomEnd)) { TrackSignal(s.playing, s.reduced) }
                Box(Modifier.size((if (small) 44.dp else 58.dp) * scale.coerceAtMost(1.5f))
                    .background(tones.tertiary, MaterialShapes.SoftBurst.toShape()), contentAlignment = Alignment.Center) {
                    Label("01", MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                        color = tones.onTertiary)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label(track.name, if (small) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall,
                    color = tones.onPrimaryContainer, maxLines = 3)
                Label(track.artist, MaterialTheme.typography.bodyMedium,
                    color = tones.onPrimaryContainer.copy(alpha = .84f), maxLines = 2)
                Spacer(Modifier.height(if (small) 2.dp else 6.dp))
                Row(Modifier.background(tones.primary, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(16.dp), tones.onPrimary)
                    Label(action, MaterialTheme.typography.labelLarge, color = tones.onPrimary)
                }
            }
        }
    }
}

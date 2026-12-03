@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.feature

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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

@Composable
internal fun SharedTransitionScope.SleeveGallery(
    lists: List<PlaylistSummary>,
    s: PlayerState,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 14.dp
        val gridColumns = ((maxWidth + gap) / (182.dp + gap)).toInt().coerceIn(2, 6)
        val usedColumns = gridColumns.coerceAtMost(lists.size.coerceAtLeast(1))
        val available = (maxWidth - gap * (usedColumns - 1)) / usedColumns
        val tileWidth = if (usedColumns < gridColumns - 1) available.coerceAtMost(256.dp) else available
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            lists.chunked(usedColumns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { PlaylistTile(it, s, Modifier.width(tileWidth)) }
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
                .testTag("playlist-art-${list.id}"), onPalette = listPalette(list.sleeve),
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
    LaunchedEffect(s, s.date, s.retry) { s.loadCharts() }
    val compact = t.size == SizeClass.Compact
    val showSearch = compact && LocalWindowDragArea.current == null
    LazyColumn(
        Modifier.widthIn(max = t.maxContent).fillMaxSize(),
        contentPadding = PaddingValues(start = t.gutter, end = t.gutter,
            top = if (compact) 12.dp else 16.dp, bottom = t.gutter + dockInset),
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
    ) {
        if (showSearch) item("search") { SearchHeader(s, true, sharedArt("search-surface")) }
        if (!compact) item("title") { Label("发现", MaterialTheme.typography.headlineLarge) }
        item("charts") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("官方排行榜", if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
                if (s.charts.isEmpty()) StatusLine(s.feedStatus[Feed.Charts] ?: "暂无榜单", loading = {
                    ChartSkeleton(withTabs = true)
                }) { s.retry++ }
                else ChartCountdown(s, compact)
            }
        }
        item("playlists") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("推荐歌单") { s.open("playlists") }
                    FilledTonalButton(onClick = { s.open("browse-playlists") },
                        modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                        Symbol(Glyph.Discover, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("歌单广场")
                    }
                }
                if (s.playlists.isEmpty()) StatusLine(s.playlistsStatus) { s.retry++ }
                else RecommendedSleeves(s)
            }
        }
        item("songs") {
            LaunchedEffect(s, s.retry) { s.loadNewSongs() }
            Column {
                SectionTitle("推荐新歌") { s.open("new") }
                if (s.newSongs.isEmpty()) StatusLine(s.feedStatus[Feed.NewSongs] ?: "暂无新歌", loading = { LoadingTracks(it) }) { s.retry++ }
                else NewSongGrid(s, t, preview = true)
            }
        }
    }
}

@Composable
internal fun SharedTransitionScope.NewSongGrid(s: PlayerState, t: IeyDensityTokens, preview: Boolean) {
    val tracks = if (preview) s.newSongs.take(8) else s.newSongs
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 640.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            tracks.chunked(columns).forEachIndexed { row, group ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    group.forEach { track ->
                        key(track.id) {
                            Box(Modifier.weight(1f).then(if (row * columns + group.indexOf(track) < 8)
                                sharedArt("new-song-${track.id}") else Modifier)) {
                                TrackRow(track, s, t, s.newSongs, "new", row == 0,
                                    row == (tracks.size - 1) / columns, segmented = true)
                            }
                        }
                    }
                    if (group.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.RecommendedSleeves(s: PlayerState) {
    val lists = s.playlists
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 540.dp
        if (narrow) {
            val shelf = rememberLazyListState()
            val side = ((maxWidth - 28.dp) / 2.15f).coerceIn(112.dp, 192.dp)
            LazyRow(Modifier.fillMaxWidth().testTag("discover-sleeves"), state = shelf,
                flingBehavior = rememberSnapFlingBehavior(shelf, snapPosition = SnapPosition.Start),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(lists, key = { it.id.toString() }) { list ->
                    PlaylistTile(list, s, Modifier.width(side).testTag("shelf-playlist-${list.id}"))
                }
            }
            return@BoxWithConstraints
        }
        // Let the chart and navigation transition draw before the carousel measures its
        // masks and covers. Retain readiness so returning from a playlist can share its art.
        var ready by rememberSaveable { mutableStateOf(false) }
        if (!ready) {
            LaunchedEffect(Unit) { withFrameNanos { ready = true } }
            Row(Modifier.fillMaxWidth().height(180.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) {
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(
                        MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(20.dp)))
                }
            }
            return@BoxWithConstraints
        }
        val state = rememberCarouselState { lists.size }
        HorizontalMultiBrowseCarousel(
            state = state, preferredItemWidth = 290.dp,
            modifier = Modifier.fillMaxWidth().height(180.dp).testTag("discover-sleeves"),
            itemSpacing = 8.dp, minSmallItemWidth = 54.dp, maxSmallItemWidth = 86.dp,
        ) { index ->
            val list = lists[index]
            val info = carouselItemDrawInfo
            Box(Modifier.fillMaxSize().clip(rememberMaskShape(RoundedCornerShape(20.dp)))) {
                Artwork(
                    list.sleeve,
                    sharedArt("cover${list.id}").fillMaxSize().testTag("playlist-art-${list.id}"),
                    radius = 0.dp,
                    captionPalette = s.artworkPalette(list.sleeve),
                    onPalette = { s.cacheTrackPalette(list.sleeve, it) },
                )
                Box(Modifier.matchParentSize().visibleCarouselItem { info.maskRect }.clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button) { s.openPlaylist(list) }
                    .semantics { contentDescription = list.name }) {
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .graphicsLayer {
                            alpha = ((size.width - 148.dp.toPx()) / 52.dp.toPx()).coerceIn(0f, 1f)
                        }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Label(list.name, MaterialTheme.typography.titleSmall, color = Color.White,
                            modifier = sharedArt("title${list.id}"), maxLines = 2)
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
                ChartSongs(preview, remember(palette, s.dark) { ambientScheme(palette, s.dark) }, s)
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
                val tones = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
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
                    Row(Modifier.height(48.dp).testTag("chart-tab-${list.id}")
                        .semantics { customActions = listOf(CustomAccessibilityAction(openLabel) { s.openPlaylist(list); true }) }
                        .selectable(active, interactionSource = tabInteractions, indication = artRipple(list.sleeve), role = Role.Tab) { select(chart) }
                        .padding(horizontal = if (small) 4.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 8.dp)) {
                        if (showArt) Artwork(list.sleeve, Modifier.size(if (small) 20.dp else 28.dp).testTag("chart-art-${list.id}"),
                            radius = 6.dp, onPalette = listPalette(list.sleeve))
                        Label(list.name, MaterialTheme.typography.labelLarge, color = ink)
                    }
                    AnimatedVisibility(reveal,
                        enter = expandHorizontally(motion.fastSpatialSpec(), Alignment.Start) + fadeIn(motion.fastEffectsSpec()),
                        exit = shrinkHorizontally(motion.fastSpatialSpec(), Alignment.Start) + fadeOut(motion.fastEffectsSpec())) {
                        Box(Modifier.height(48.dp).width(if (compact) 48.dp else 36.dp).testTag("chart-open-${list.id}")
                            .clickable(interactionSource = arrowInteractions, indication = artRipple(list.sleeve),
                                enabled = reveal, role = Role.Button) { s.openPlaylist(list) }
                            .semantics { contentDescription = openLabel }, contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) {
                            Symbol(Glyph.Down, Modifier.size(18.dp).rotate(-90f), ink)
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
        if (withTabs) Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            repeat(4) { Spacer(Modifier.weight(1f, fill = false).width(86.dp).height(34.dp).background(color, RoundedCornerShape(12.dp))) }
        }
        ChartPodium(lead = { modifier ->
            BoxWithConstraints(modifier) {
                val art = chartArtSize(maxWidth)
                Row(Modifier.fillMaxWidth().background(color, RoundedCornerShape(24.dp, 42.dp, 24.dp, 24.dp))
                    .padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Spacer(Modifier.size(art).background(bar, RoundedCornerShape(22.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.fillMaxWidth(.8f).height(16.dp).background(bar, CircleShape))
                        Spacer(Modifier.fillMaxWidth(.5f).height(9.dp).background(bar, CircleShape))
                    }
                }
            }
        }, runners = { modifier, wide ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(2) { index ->
                    Row(Modifier.fillMaxWidth().height(if (wide) 78.dp else 48.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Spacer(Modifier.width(22.dp).height(14.dp).background(color, CircleShape))
                        Spacer(Modifier.size(if (wide) 54.dp else 42.dp).background(color, RoundedCornerShape(8.dp)))
                        Spacer(Modifier.fillMaxWidth(if (index == 0) .52f else .68f).height(12.dp).background(color, CircleShape))
                    }
                }
            }
        })
    }
}

private fun chartArtSize(width: Dp) = (width * if (width < 420.dp) .36f else .43f).coerceIn(84.dp, 212.dp)

@Composable
private fun ChartPodium(showRunners: Boolean = true, lead: @Composable (Modifier) -> Unit,
    runners: @Composable (Modifier, Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            lead(Modifier.weight(1.22f))
            if (showRunners) runners(Modifier.weight(1f), true)
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lead(Modifier.fillMaxWidth())
            if (showRunners) runners(Modifier.fillMaxWidth(), false)
        }
    }
}

@Composable
private fun ChartSongs(chart: ChartPreview, tones: ColorScheme, s: PlayerState) {
    fun play(track: TrackSummary) = s.play(track, chart.tracks, "playlist/${chart.playlist.id}")
    val first = chart.tracks.first()
    ChartPodium(showRunners = chart.tracks.size > 1, lead = { modifier ->
        val current = first.id == s.track?.id && s.queueSource == "playlist/${chart.playlist.id}"
        SongActions(s, first, modifier) { menu ->
            ChartLead(s, first, "playlist/${chart.playlist.id}", tones, first.id == s.track?.id, s.playing, s.reduced, Modifier.testTag("chart-song-${chart.playlist.id}-${first.id}"), menu) {
                if (current) s.togglePlayback() else play(first)
            }
        }
    }, runners = { modifier, wide ->
        Column(modifier, verticalArrangement = Arrangement.Center) {
            chart.tracks.drop(1).take(2).forEachIndexed { index, track ->
                if (index != 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
                val playing = track.id == s.track?.id && s.playing && s.queueSource == "playlist/${chart.playlist.id}"
                SongActions(s, track) { menu ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .combinedClickable(interactionSource = null, indication = artRipple(track.sleeve), role = Role.Button, onClickLabel = (if (playing) "暂停" else "播放") + track.name,
                            onLongClick = menu, onLongClickLabel = "歌曲操作") {
                            if (track.id == s.track?.id && s.queueSource == "playlist/${chart.playlist.id}") s.togglePlayback()
                            else play(track)
                        }
                        .testTag("chart-song-${chart.playlist.id}-${track.id}")
                        .padding(horizontal = 8.dp, vertical = if (wide) 12.dp else 2.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Label("0${index + 2}", MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Light),
                            color = tones.primary)
                        Box(Modifier.size(if (wide) 54.dp else 42.dp), contentAlignment = Alignment.BottomEnd) {
                            SongCover(s, track.sleeve, Modifier.fillMaxSize().padding(end = 5.dp, bottom = 2.dp), "playlist/${chart.playlist.id}")
                            if (track.id == s.track?.id) TrackSignal(s.playing, s.reduced)
                        }
                        Column(Modifier.weight(1f)) {
                            TrackTitle(track.name, track.id == s.track?.id && s.playing, style = MaterialTheme.typography.titleMedium)
                            Label(track.artist, MaterialTheme.typography.bodySmall, muted = true)
                        }
                        SongActionButton(track, menu)
                    }
                }
            }
        }
    })
}

@Composable
private fun ChartLead(s: PlayerState, track: TrackSummary, source: String, tones: ColorScheme, current: Boolean, playback: Boolean, reduced: Boolean, modifier: Modifier, openMenu: () -> Unit, play: () -> Unit) {
    val playing = current && playback
    val action = if (playing) "暂停" else "播放"
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val small = maxWidth < 420.dp
        val art = chartArtSize(maxWidth)
        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 42.dp, bottomEnd = 24.dp, bottomStart = 24.dp)
        Row(Modifier.fillMaxWidth().clip(shape).background(tones.primaryContainer)
            .combinedClickable(interactionSource = null, indication = artRipple(track.sleeve), role = Role.Button, onClickLabel = "$action${track.name}", onLongClick = openMenu, onLongClickLabel = "歌曲操作", onClick = play)
            .padding(start = 10.dp, end = if (small) 14.dp else 20.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (small) 12.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(art), contentAlignment = Alignment.BottomStart) {
                SongCover(s, track.sleeve, Modifier.fillMaxSize().padding(start = 8.dp, bottom = 8.dp), source)
                if (current) Box(Modifier.align(Alignment.BottomEnd)) { TrackSignal(playing, reduced) }
                Box(Modifier.size(if (small) 44.dp else 58.dp)
                    .background(tones.tertiary, MaterialShapes.SoftBurst.toShape()), contentAlignment = Alignment.Center) {
                    Label("01", MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                        color = tones.onTertiary)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TrackTitle(track.name, playing, style = if (small) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall, maxLines = 3)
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

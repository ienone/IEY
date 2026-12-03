@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package studio.iey.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
internal fun SharedTransitionScope.DiscoverPage(s: PlayerState, t: IeyDensityTokens) {
    LaunchedEffect(s, s.date, s.retry) { s.loadCharts() }
    val compact = t.size == SizeClass.Compact
    if (!compact) Label("发现", MaterialTheme.typography.headlineLarge)
    if (s.charts.isEmpty()) {
        Label("官方排行榜", MaterialTheme.typography.titleLarge)
        StatusLine(s.feedStatus[Feed.Charts] ?: "暂无榜单") { s.retry++ }
    } else ChartCountdown(s, compact)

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
    Column {
        SectionTitle("推荐新歌") { s.open("new") }
        if (s.newSongs.isEmpty()) StatusLine(s.feedStatus[Feed.NewSongs] ?: "暂无新歌", loading = { LoadingTracks(it) }) { s.retry++ }
        else NewSongGrid(s, t, preview = true)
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
    val state = rememberCarouselState { lists.size }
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
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Label(list.name, MaterialTheme.typography.titleSmall, color = Color.White,
                        modifier = sharedArt("title${list.id}"), maxLines = 2)
                    Label("${list.trackCount} 首", MaterialTheme.typography.labelMedium, color = Color.White)
                }
                Spacer(Modifier.matchParentSize().visibleCarouselItem { info.maskRect }.clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button) { s.openPlaylist(list) }
                    .semantics { contentDescription = list.name })
            }
        }
    }
}

@Composable
private fun ChartCountdown(s: PlayerState, compact: Boolean) {
    val charts = s.charts
    var selectedId by rememberSaveable { mutableStateOf(charts.first().playlist.id.toString()) }
    val selected = charts.firstOrNull { it.playlist.id.toString() == selectedId } ?: charts.first()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label("官方排行榜", if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f, fill = compact))
            TextButton(onClick = { s.openPlaylist(selected.playlist) },
                modifier = Modifier.testTag("chart-open-${selected.playlist.id}")) {
                Text("完整榜单")
                Spacer(Modifier.width(4.dp))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val small = maxWidth < 520.dp
            val showArt = maxWidth >= 330.dp
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                charts.forEach { chart ->
                    val sleeve = chart.playlist.sleeve
                    val palette = s.artworkPalette(sleeve)
                    val tones = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
                    val active = chart.playlist.id == selected.playlist.id
                    val tab = if (small) Modifier.weight(1f) else Modifier
                    val corner by animateDpAsState(if (active) 12.dp else 22.dp, MaterialTheme.motionScheme.fastSpatialSpec())
                    val fill by animateColorAsState(if (active) tones.tertiary else Color.Transparent,
                        MaterialTheme.motionScheme.fastEffectsSpec())
                    Row(tab.height(44.dp).clip(RoundedCornerShape(corner))
                        .background(fill)
                        .selectable(active, interactionSource = null, indication = artRipple(sleeve), role = Role.Tab) { selectedId = chart.playlist.id.toString() }
                        .padding(horizontal = if (small) 3.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 8.dp, Alignment.CenterHorizontally)) {
                        if (showArt) Artwork(sleeve,
                            Modifier.size(if (small) 20.dp else 28.dp).testTag("chart-art-${chart.playlist.id}"),
                            radius = 6.dp, onPalette = { s.cacheTrackPalette(sleeve, it) })
                        Label(chart.playlist.name, MaterialTheme.typography.labelLarge,
                            color = if (active) tones.onTertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Crossfade(selected, animationSpec = if (s.reduced) snap() else MaterialTheme.motionScheme.fastEffectsSpec()) { chart ->
            val palette = s.artworkPalette(chart.playlist.sleeve)
            val tones = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
            if (chart.tracks.isNotEmpty()) ChartSongs(chart, tones, s)
            else Label("暂无上榜歌曲", muted = true)
        }
    }
}

@Composable
private fun ChartSongs(chart: ChartPreview, tones: ColorScheme, s: PlayerState) {
    fun play(track: TrackSummary) = s.play(track, chart.tracks, "playlist/${chart.playlist.id}")
    val first = chart.tracks.first()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 720.dp
        val lead: @Composable (Modifier) -> Unit = { modifier ->
            val current = first.id == s.track?.id && s.queueSource == "playlist/${chart.playlist.id}"
            SongActions(s, first, modifier) { menu ->
                ChartLead(s, first, "playlist/${chart.playlist.id}", tones, first.id == s.track?.id, s.playing, s.reduced, Modifier.testTag("chart-song-${chart.playlist.id}-${first.id}"), menu) {
                    if (current) s.togglePlayback() else play(first)
                }
            }
        }
        val others: @Composable (Modifier) -> Unit = { modifier ->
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
        }
        if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            lead(Modifier.weight(1.22f))
            if (chart.tracks.size > 1) others(Modifier.weight(1f))
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lead(Modifier.fillMaxWidth())
            if (chart.tracks.size > 1) others(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ChartLead(s: PlayerState, track: TrackSummary, source: String, tones: ColorScheme, current: Boolean, playback: Boolean, reduced: Boolean, modifier: Modifier, openMenu: () -> Unit, play: () -> Unit) {
    val playing = current && playback
    val action = if (playing) "暂停" else "播放"
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val small = maxWidth < 420.dp
        val art = (maxWidth * if (small) .36f else .43f).coerceIn(84.dp, 212.dp)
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

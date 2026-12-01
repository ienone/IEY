@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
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
internal fun StatusLine(text: String, retry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(text, muted = true)
        if (text.endsWith("失败")) TextButton(onClick = retry) { Text("重试") }
    }
}

@Composable
internal fun SharedTransitionScope.SleeveGallery(
    lists: List<PlaylistSummary>,
    s: PlayerState,
    all: Boolean = false,
    libraryShelf: Boolean = false,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (all) {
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
        } else {
            val gap = if (maxWidth < 520.dp) 16.dp else 12.dp
            val preferredWidth = if (libraryShelf) 176.dp else 154.dp
            val columns = (maxWidth / preferredWidth).toInt().coerceIn(2, 6).coerceAtMost(lists.size.coerceAtLeast(1))
            val size = if (maxWidth < 520.dp && lists.size > 2) {
                // Leave a glimpse of the next cover while keeping two complete titles in view.
                (maxWidth - gap * 2) / (if (libraryShelf) 2.1f else 7f / 3f)
            } else ((maxWidth - gap * (columns - 1)) / columns).coerceAtMost(268.dp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                items(lists, key = { it.id.toString() }) {
                    PlaylistTile(it, s, Modifier.width(size))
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
        modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) {
            s.open("list/${list.id}")
        }
    ) {
        Artwork(
            list.sleeve,
            sharedArt("cover${list.id}")
                .fillMaxWidth()
                .aspectRatio(1f)
                .testTag("playlist-art-${list.id}"),
        )
        Label(
            list.name,
            MaterialTheme.typography.labelLarge,
            modifier = sharedArt("title${list.id}").fillMaxWidth().padding(top = 6.dp),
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
    LaunchedEffect(s.repository, s.retry) { s.loadCharts() }
    Label("发现", MaterialTheme.typography.headlineLarge)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle("推荐歌单") { s.open("playlists") }
        if (s.playlists.isEmpty()) StatusLine(s.playlistsStatus) { s.retry++ }
        else SleeveGallery(s.playlists, s)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val charts = s.charts
        if (charts.isEmpty()) {
            Label("官方排行榜", MaterialTheme.typography.titleLarge)
            StatusLine(s.feedStatus[Feed.Charts] ?: "暂无榜单") { s.retry++ }
        }
        else BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 540.dp) {
                var selected by rememberSaveable { mutableIntStateOf(0) }
                val chart = charts.getOrElse(selected) { charts.first() }
                val showIcon = maxWidth >= 338.dp
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Label("官方排行榜", MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { s.open("list/${chart.playlist.id}") },
                            modifier = Modifier.testTag("chart-open-${chart.playlist.id}")) {
                            Text("完整榜单")
                            Spacer(Modifier.width(4.dp))
                            Symbol(Glyph.Forward, Modifier.size(15.dp), LocalContentColor.current)
                        }
                    }
                    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        charts.forEachIndexed { index, item ->
                            val active = chart.playlist.id == item.playlist.id
                            val sleeve = item.playlist.sleeve
                            val palette = s.trackPalette(sleeve) ?: sleeve.palette
                            val tones = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
                            Row(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(if (active) 16.dp else 10.dp))
                                .background(if (active) tones.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                                .selectable(active, role = Role.Tab) { selected = index },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                if (showIcon) {
                                    Artwork(sleeve, Modifier.size(21.dp), radius = 5.dp, onPalette = { s.cacheTrackPalette(sleeve, it) })
                                    Spacer(Modifier.width(4.dp))
                                }
                                Label(item.playlist.name, MaterialTheme.typography.labelLarge,
                                    color = if (active) tones.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    ChartTracks(chart, s, Modifier.fillMaxWidth(), showHeader = false)
                }
            } else {
                val columns = if (maxWidth >= 980.dp) 4 else 2
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label("官方排行榜", MaterialTheme.typography.titleLarge)
                    charts.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { ChartTracks(it, s, Modifier.weight(1f)) }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
    Column {
        SectionTitle("推荐新歌") { s.open("new") }
        if (s.newSongs.isEmpty()) StatusLine(s.feedStatus[Feed.NewSongs] ?: "暂无新歌") { s.retry++ }
        else TrackRows(s.newSongs.take(8), s, t, s.newSongs)
    }
}

@Composable
private fun ChartTracks(chart: ChartPreview, s: PlayerState, modifier: Modifier, showHeader: Boolean = true) {
    val list = chart.playlist
    val sleeve = list.sleeve
    val palette = s.trackPalette(sleeve) ?: sleeve.palette
    val tones = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
        if (showHeader) Row(Modifier.fillMaxWidth().background(tones.secondaryContainer).clickable(role = Role.Button) {
            s.open("list/${list.id}")
        }.testTag("chart-open-${list.id}").padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Artwork(sleeve, Modifier.size(48.dp).testTag("chart-art-${list.id}"), radius = 9.dp,
                onPalette = { s.cacheTrackPalette(sleeve, it) })
            Label(list.name, MaterialTheme.typography.titleMedium, color = tones.onSecondaryContainer, modifier = Modifier.weight(1f))
            Symbol(Glyph.Forward, Modifier.size(16.dp), tones.onSecondaryContainer)
        }
        chart.tracks.take(3).forEachIndexed { index, track ->
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "播放${track.name}") {
                s.play(track, chart.tracks, "playlist/${list.id}")
            }.testTag("chart-song-${list.id}-${track.id}").padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Label("${index + 1}", MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (index == 0) tones.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(19.dp))
                Column(Modifier.weight(1f)) {
                    TrackTitle(track.name, track.id == s.track?.id && s.playing, style = MaterialTheme.typography.titleSmall)
                    Label(track.artist, MaterialTheme.typography.bodySmall, muted = true)
                }
            }
        }
    }
}

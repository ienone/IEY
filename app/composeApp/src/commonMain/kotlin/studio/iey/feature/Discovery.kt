@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 154.dp).toInt().coerceIn(2, 6)
        if (all) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                lists.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { PlaylistTile(it, s, Modifier.weight(1f)) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        } else {
            val gap = if (maxWidth < 520.dp) 16.dp else 12.dp
            val size =
                if (maxWidth < 520.dp) ((maxWidth - gap * 2) * (3f / 7f)).coerceIn(1.dp, 124.dp)
                else (maxWidth - gap * (columns - 1)) / columns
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
    TonalGroup {
        SectionTitle("推荐歌单") { s.open("playlists") }
        if (s.playlists.isEmpty()) StatusLine(s.playlistsStatus) { s.retry++ }
        else SleeveGallery(s.playlists, s)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label("官方排行榜", MaterialTheme.typography.titleLarge)
        if (s.charts.isEmpty()) StatusLine(s.feedStatus[Feed.Charts] ?: "暂无榜单") { s.retry++ }
        else
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 610.dp) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    s.charts.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { chart ->
                                val sleeve = chart.playlist.sleeve
                                val palette = s.trackPalette(sleeve) ?: sleeve.palette
                                val tones = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
                                Surface(
                                    onClick = { s.open("list/${chart.playlist.id}") },
                                    modifier = Modifier.weight(1f),
                                    color = tones.surfaceContainerLow,
                                    contentColor = tones.onSurface,
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Artwork(
                                            chart.playlist.sleeve,
                                            Modifier.size(78.dp)
                                                .testTag("chart-art-${chart.playlist.id}"),
                                            onPalette = { s.cacheTrackPalette(sleeve, it) },
                                        )
                                        Column(
                                            Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Label(
                                                chart.playlist.name,
                                                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            )
                                            chart.tracks.take(3).forEachIndexed { index, song ->
                                                Row(verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Label("${index + 1}", MaterialTheme.typography.labelMedium,
                                                        color = tones.primary)
                                                    Label(song.name, MaterialTheme.typography.bodySmall,
                                                        color = tones.onSurface)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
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

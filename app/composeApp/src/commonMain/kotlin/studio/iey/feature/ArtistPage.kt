package studio.iey.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.AmbientPalette
import studio.iey.theme.ArtworkFade
import studio.iey.theme.ambientScheme
import studio.iey.theme.artworkFade

@Composable
internal fun ArtistPage(s: PlayerState, detail: CatalogDetail) {
    val source = "artist/${detail.entry.id}"
    ArtistHeader(s, detail, source)
    ArtistCatalog(s, detail, source)
}

@Composable
internal fun ArtistCatalog(s: PlayerState, detail: CatalogDetail, source: String) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        listOf("热门歌曲", "专辑").forEachIndexed { index, title ->
            val selected = section == index
            val colors = MaterialTheme.colorScheme
            Column(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .selectable(selected, role = Role.Tab) { section = index }
                    .padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                    Label(title, MaterialTheme.typography.titleLarge,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                }
                Spacer(Modifier.size(28.dp, 4.dp)
                    .background(if (selected) colors.primary else Color.Transparent, CircleShape))
            }
        }
    }
    if (section == 1) {
        CatalogResults(
            load = { offset, limit -> s.repository.artistAlbums(detail.entry.id, offset, limit) },
            id = CatalogEntry::id,
            searching = false,
        ) { releases -> ArtistReleases(releases) { s.open("album/${it.id}") } }
    } else if (detail.tracks.isEmpty()) {
        Label("暂无热门歌曲", muted = true)
    } else {
        var visible by rememberSaveable { mutableIntStateOf(10) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 680.dp * LocalDensity.current.fontScale) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                detail.tracks.take(visible).chunked(columns).forEachIndexed { rowIndex, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEachIndexed { index, track ->
                            key(track.id) {
                                val rank = rowIndex * columns + index + 1
                                ArtistSong(s, track, rank, Modifier.weight(1f)) {
                                    s.play(track, detail.tracks, source)
                                }
                            }
                        }
                        if (row.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        if (visible < detail.tracks.size) {
            TextButton(onClick = { visible += 20 }) { Text("加载更多曲目") }
        }
    }
}

@Composable
private fun ArtistHeader(s: PlayerState, detail: CatalogDetail, source: String) {
    val colors = MaterialTheme.colorScheme
    val artist = detail.entry
    val sleeve = Sleeve(artist.id, artist.coverUrl)
    var portraitPalette by remember(sleeve) { mutableStateOf<AmbientPalette?>(null) }
    val photoTone = remember(portraitPalette, s.dark) {
        portraitPalette?.let { ambientScheme(it, s.dark).secondaryContainer }
    }
    val panel by animateColorAsState(lerp(colors.surfaceContainer, photoTone ?: colors.primaryContainer, .55f))
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(panel)) {
        val wide = maxWidth >= 610.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val hasPhoto = !artist.coverUrl.isNullOrBlank()
        if (wide || !hasPhoto) {
            val photoWidth = if (hasPhoto) maxWidth * .57f else 0.dp
            val bridge = lerp(panel, portraitPalette?.c1 ?: panel, if (s.dark) .17f else .13f)
            if (hasPhoto) Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to panel, .16f to panel, .44f to bridge, 1f to bridge
            )), contentAlignment = Alignment.CenterEnd) {
                Artwork(sleeve, Modifier.width(photoWidth).fillMaxHeight().testTag("catalog-portrait")
                    .artworkFade(ArtworkFade.PortraitLeft, bridge), radius = 0.dp,
                    onPalette = { portraitPalette = it })
            }
            Column(
                Modifier.fillMaxWidth().padding(end = photoWidth * .80f).heightIn(min = if (wide) 236.dp else 160.dp)
                    .padding(horizontal = if (wide) 28.dp else 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface, size = 40.dp)
                Spacer(Modifier.height(8.dp))
                ArtistName(artist.name, wide)
                ArtistBiography(detail.biography)
                if (detail.tracks.isNotEmpty()) Spacer(Modifier.height(12.dp))
                ArtistPlayButton(s, detail, source)
            }
        } else {
            Column {
                Box(Modifier.fillMaxWidth().heightIn(min = 182.dp)) {
                    Artwork(sleeve, Modifier.matchParentSize().testTag("catalog-portrait")
                        .artworkFade(ArtworkFade.PortraitBottom, panel), radius = 0.dp,
                        onPalette = { portraitPalette = it })
                    Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = .49f), .43f to Color.Transparent)))
                    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp)) {
                        CompositionLocalProvider(LocalContentColor provides Color.White) {
                            Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface, size = 40.dp)
                        }
                        Spacer(Modifier.height(84.dp))
                        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                            ArtistName(artist.name, false)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp)) {
                    ArtistBiography(detail.biography)
                    if (!detail.biography.isNullOrBlank()) Spacer(Modifier.height(10.dp))
                    ArtistPlayButton(s, detail, source)
                }
            }
        }
    }
}

@Composable
internal fun ArtistPlayButton(s: PlayerState, detail: CatalogDetail, source: String) {
    if (detail.tracks.isEmpty()) return
    val current = s.queueSource == source
    val playing = current && s.playing
    Button(onClick = {
        if (current) s.togglePlayback() else s.play(detail.tracks.first(), detail.tracks, source)
    }) {
        Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (playing) "暂停" else "播放热门歌曲")
    }
}

@Composable
private fun ArtistName(name: String, wide: Boolean) {
    Text(name, style = (if (wide) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineLarge)
        .copy(fontWeight = FontWeight.Bold))
}

@Composable
internal fun ArtistBiography(biography: String?) {
    if (biography.isNullOrBlank()) return
    var overflow by remember(biography) { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(6.dp))
    Text(
        biography.trim(), Modifier.testTag("artist-bio"), style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis,
        onTextLayout = { overflow = it.hasVisualOverflow },
    )
    if (overflow) TextButton(onClick = { open = true }) { Text("完整简介") }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("歌手简介") },
        text = { Text(biography, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } },
    )
}

@Composable
private fun ArtistSong(s: PlayerState, track: TrackSummary, rank: Int, modifier: Modifier, play: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = s.track?.id == track.id
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val base = if (current) colors.secondaryContainer else colors.surface
    val sleeve = track.sleeve
    val accent = s.trackPalette(sleeve)?.c0 ?: colors.primary
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(if (hovered) lerp(base, accent, .20f) else base)
            .clickable(interactionSource = interactions, indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button, onClick = play)
            .heightIn(min = 72.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Label(rank.toString(), MaterialTheme.typography.labelLarge, muted = true, modifier = Modifier.width(20.dp))
        Artwork(sleeve, Modifier.size(52.dp), radius = 9.dp, onPalette = { s.cacheTrackPalette(sleeve, it) })
        Column(Modifier.weight(1f)) {
            TrackTitle(track.name, current && s.playing)
            val album = track.album.trim()
            if (album.isNotEmpty() && !album.equals(track.name.trim(), ignoreCase = true)) {
                Label(album, MaterialTheme.typography.bodySmall, muted = true)
            }
        }
        TimeLabel(track.seconds)
    }
}

@Composable
private fun ArtistReleases(releases: List<CatalogEntry>, open: (CatalogEntry) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 16.dp
        val columns = ((maxWidth + gap) / (165.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) + gap))
            .toInt().coerceIn(if (maxWidth >= 296.dp) 2 else 1, 6)
        Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
            releases.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { release ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { open(release) }
                        ) {
                            Artwork(Sleeve(release.id, release.coverUrl),
                                Modifier.fillMaxWidth().aspectRatio(1f).testTag("release-art-${release.id}"),
                                radius = 12.dp)
                            Label(release.name, MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 8.dp), maxLines = 2)
                            val metadata = remember(release.publishedMs, release.trackCount) {
                                listOfNotNull(
                                    release.publishedMs?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).year.toString() },
                                    release.trackCount?.takeIf { it > 0 }?.let { "$it 首" },
                                ).joinToString(" · ")
                            }
                            if (metadata.isNotEmpty()) Label(metadata, MaterialTheme.typography.bodySmall, muted = true)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

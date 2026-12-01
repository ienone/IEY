package studio.iey.feature

import androidx.compose.animation.SharedTransitionScope

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.catalogList
import studio.iey.navigation.PlayerState
import studio.iey.theme.AmbientPalette
import studio.iey.theme.ArtworkFade
import studio.iey.theme.IeyDensityTokens
import studio.iey.theme.SizeClass
import studio.iey.theme.ambientScheme
import studio.iey.theme.artworkFade

@Composable
internal fun SharedTransitionScope.ArtistPage(s: PlayerState, detail: CatalogDetail, tokens: IeyDensityTokens, dockInset: Dp) {
    val source = "artist/${detail.entry.id}"
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val phone = tokens.size == SizeClass.Compact
        if (phone || maxWidth < 660.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            val photo = if (phone) detail.portraitUrl ?: detail.entry.coverUrl else detail.entry.coverUrl
            CompactArtistPage(s, detail, photo, tokens.gutter, dockInset)
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                ArtistHeader(s, detail, source)
                Column(Modifier.widthIn(max = tokens.maxContent).fillMaxWidth()
                    .padding(start = tokens.gutter, end = tokens.gutter, top = 16.dp, bottom = tokens.gutter + dockInset),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ArtistCatalog(s, detail, source)
                }
            }
        }
    }
}

@Composable
internal fun SharedTransitionScope.ArtistCatalog(s: PlayerState, detail: CatalogDetail, source: String) {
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
                    .testTag(if (index == 0) "artist-songs-tab" else "artist-releases-tab")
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
        ArtistDiscography(s, detail.entry.id)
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
    var coverAspect by remember(sleeve) { mutableFloatStateOf(16f / 13f) }
    var portraitPalette by remember(sleeve) { mutableStateOf<AmbientPalette?>(null) }
    val photoTone = remember(portraitPalette, s.dark) {
        portraitPalette?.let { ambientScheme(it, s.dark).secondaryContainer }
    }
    val panel by animateColorAsState(lerp(colors.surfaceContainer, photoTone ?: colors.primaryContainer, .55f))
    BoxWithConstraints(Modifier.fillMaxWidth().background(panel).testTag("artist-header")) {
        val hasPhoto = !sleeve.url.isNullOrBlank()
        val photoHeight = if (hasPhoto) minOf(300.dp, maxWidth * .34f, maxWidth * .48f / coverAspect) else 0.dp
        val photoWidth = photoHeight * coverAspect
        val feather = photoWidth * .22f
        val photoStart = if (hasPhoto) 1f - (photoWidth + feather) / maxWidth else 1f
        val gutter = 28.dp
        val bridge = lerp(panel, portraitPalette?.c1 ?: panel, if (s.dark) .36f else .24f)
        if (hasPhoto) {
            Spacer(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to panel, photoStart * .38f to panel, photoStart to bridge, 1f to bridge,
            )))
            Box(
                Modifier.matchParentSize().wrapContentWidth(Alignment.End).width(photoWidth + feather)
                    .artworkFade(ArtworkFade.PortraitLeft, bridge, sourceLeft = feather),
                contentAlignment = Alignment.TopEnd,
            ) {
                Artwork(sleeve, Modifier.width(photoWidth).fillMaxHeight().testTag("catalog-portrait"),
                    radius = 0.dp, decodePixels = 1024, cropArtistMatte = true,
                    onAspectRatio = { coverAspect = it }, onPalette = { portraitPalette = it })
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(end = photoWidth + feather)
                .heightIn(min = if (hasPhoto) photoHeight else 160.dp)
                .padding(horizontal = gutter, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface, size = 40.dp)
            Spacer(Modifier.height(8.dp))
            ArtistName(artist.name)
            ArtistBiography(detail.biography)
            Spacer(Modifier.height(12.dp))
            ArtistActions(s, detail, source)
        }
    }
}

@Composable
internal fun ArtistActions(s: PlayerState, detail: CatalogDetail, source: String) {
    val current = s.queueSource == source
    val playing = current && s.playing
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (detail.tracks.isNotEmpty()) Button(onClick = {
            if (current) s.togglePlayback() else s.play(detail.tracks.first(), detail.tracks, source)
        }, modifier = Modifier.heightIn(min = 48.dp)) {
            Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (playing) "暂停" else "播放热门歌曲")
        }
        SaveCatalogButton(s, SavedMedia.Artists, detail.entry)
    }
}

@Composable
private fun ArtistName(name: String) {
    Text(name, style = MaterialTheme.typography.displayMedium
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
    SongActions(s, track, modifier) { openMenu ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (hovered) lerp(base, accent, .20f) else base)
                .combinedClickable(interactionSource = interactions, indication = androidx.compose.foundation.LocalIndication.current,
                    onLongClick = openMenu, onLongClickLabel = "歌曲操作",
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
            SongActionButton(track, openMenu)
        }
    }
}

@Composable
private fun SharedTransitionScope.ArtistDiscography(s: PlayerState, artistId: ULong) {
    val releases = remember(s.repository, artistId) {
        catalogList(CatalogEntry::id) { offset, limit -> s.repository.artistAlbums(artistId, offset, limit) }
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(releases) { releases.loadMore() }
    if (releases.items.isNotEmpty()) AlbumGallery(releases.items, open = s::openAlbum)
    when {
        releases.failed -> StatusLine("加载失败") { scope.launch { releases.loadMore() } }
        releases.loading -> Label("正在加载", muted = true)
        releases.complete && releases.items.isEmpty() -> Label("暂无专辑", muted = true)
        !releases.complete -> TextButton(onClick = { scope.launch { releases.loadMore() } }) { Text("加载更多") }
    }
}

@Composable
internal fun SharedTransitionScope.AlbumGallery(releases: List<CatalogEntry>, showArtists: Boolean = false, minTileWidth: Dp = 165.dp, open: (CatalogEntry) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 16.dp
        val columns = ((maxWidth + gap) / (minTileWidth * LocalDensity.current.fontScale.coerceAtLeast(1f) + gap))
            .toInt().coerceIn(if (maxWidth >= 296.dp) 2 else 1, 6)
        val cellWidth = (maxWidth - gap * (columns - 1)) / columns
        val titleStyle = MaterialTheme.typography.titleMedium
        val measure = androidx.compose.ui.text.rememberTextMeasurer()
        val labelWidth = with(LocalDensity.current) { (cellWidth - 8.dp).roundToPx().coerceAtLeast(1) }
        Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
            releases.chunked(columns).forEach { row ->
                val lines = remember(row, labelWidth, titleStyle, measure) {
                    if (row.any { measure.measure(it.name, titleStyle, constraints = androidx.compose.ui.unit.Constraints(maxWidth = labelWidth)).lineCount > 1 }) 2 else 1
                }
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { release ->
                        AlbumTile(release, Modifier.weight(1f), lines, showArtists, open)
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun SharedTransitionScope.AlbumTile(release: CatalogEntry, modifier: Modifier, titleLines: Int,
    showArtists: Boolean, open: (CatalogEntry) -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { open(release) }
    ) {
        Artwork(Sleeve(release.id, release.coverUrl),
            sharedArt("album-art/${release.id}").fillMaxWidth().aspectRatio(1f).testTag("release-art-${release.id}"),
            radius = 12.dp)
        BalancedText(release.name, MaterialTheme.typography.titleMedium, MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
            minLines = titleLines, maxLines = 2)
        if (showArtists && release.artists.isNotEmpty()) Label(release.artists.joinToString(" / "),
            MaterialTheme.typography.bodyMedium, muted = true, modifier = Modifier.padding(horizontal = 4.dp))
        val metadata = remember(release.publishedMs, release.trackCount) {
            listOfNotNull(
                release.publishedMs?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).year.toString() },
                release.trackCount?.takeIf { it > 0 }?.let { "$it 首" },
            ).joinToString(" · ")
        }
        if (metadata.isNotEmpty()) Label(metadata, MaterialTheme.typography.bodySmall, muted = true, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

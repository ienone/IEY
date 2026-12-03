package studio.iey.feature

import androidx.compose.animation.core.animateDpAsState

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.time.Instant
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.ArtistBrowse
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.ArtistPage(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse,
    tokens: IeyDensityTokens, dockInset: Dp) {
    val phone = tokens.size == SizeClass.Compact
    val photo = if (phone || s.squareArtistPhoto) detail.portraitUrl ?: detail.entry.coverUrl else detail.entry.coverUrl
    var palette by remember(detail.entry.id, photo) { mutableStateOf<AmbientPalette?>(null) }
    val photoColors = palette?.let { artistPhotoColors(it, s.dark, LocalPaletteStyle.current) }
    val colors = collectionColors(palette, s.dark)
    SurfaceTheme(colors) {
        ArtistLayout(s, detail, browser, tokens, dockInset, phone, photo, photoColors) { palette = it }
    }
}

@Composable
private fun SharedTransitionScope.ArtistLayout(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse,
    tokens: IeyDensityTokens, dockInset: Dp, phone: Boolean, photo: String?, photoColors: ArtistPhotoColors?,
    onPalette: (AmbientPalette) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (phone || maxWidth < 660.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            CompactArtistPage(s, detail, browser, photo, tokens, dockInset, photoColors, onPalette)
        } else {
            ArtistContent(s, detail, browser, tokens, dockInset, stacked = false, photoColors = photoColors) {
                ArtistHeader(s, detail, photo, "artist/${detail.entry.id}", tokens, photoColors, onPalette)
            }
            val pinned by remember(browser) { derivedStateOf { browser.list.firstVisibleItemIndex >= 1 } }
            val scope = rememberCoroutineScope()
            AnimatedVisibility(pinned, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 1.dp) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (LocalToolbarNavigation.current) tokens.gutter else DetailBackInset, end = tokens.gutter).testTag("artist-pinned-bar"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailBack(s)
                        Row(Modifier.weight(1f, fill = false).clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "回到页首") { scope.launch { browser.list.animateScrollToItem(0) } }
                            .heightIn(min = 48.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AccountAvatar(detail.portraitUrl ?: detail.entry.coverUrl, Modifier.size(34.dp), 18.dp)
                            Label(detail.entry.name, MaterialTheme.typography.titleMedium)
                        }
                        ArtistSectionMenu(browser, contentIndex = 2, barHeight = 56.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ArtistSectionMenu(browser: ArtistBrowse, contentIndex: Int, barHeight: Dp) {
    var open by remember { mutableStateOf(false) }
    val height = with(LocalDensity.current) { barHeight.roundToPx() }
    val current = if (browser.showReleases) "专辑" else "热门歌曲"
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("artist-section-menu")
            .semantics { contentDescription = "$current，切换分区" }, contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(current, maxLines = 1)
            Symbol(Glyph.Down, Modifier.size(16.dp))
        }
        IeyMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf("热门歌曲", "专辑").forEachIndexed { index, section ->
                DropdownMenuItem(text = { Text(section) }, modifier = Modifier.testTag("artist-jump-$index"), onClick = {
                    open = false
                    browser.showReleases = index == 1
                    browser.list.requestScrollToItem(contentIndex, -height)
                })
            }
        }
    }
}

@Composable
internal fun SharedTransitionScope.ArtistContent(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse,
    tokens: IeyDensityTokens, inset: Dp, stacked: Boolean, photoColors: ArtistPhotoColors? = null, header: @Composable () -> Unit) {
    val gutter = tokens.gutter
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val releases = browser.releases
    val albums = browser.showReleases
    val scope = rememberCoroutineScope()
    val source = "artist/${detail.entry.id}"
    val surface = MaterialTheme.colorScheme.surface
    val panel = photoColors?.panel ?: MaterialTheme.colorScheme.surfaceContainer
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind {
        drawRect(surface)
        // Anchor the wash to the measured tabs. Fade it out as they scroll offscreen.
        if (!stacked) browser.list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "tabs" }?.let { tabs ->
            val edge = tabs.offset.toFloat()
            val visible = (1f + edge / tabs.size.coerceAtLeast(1)).coerceIn(0f, 1f)
            drawRect(Brush.verticalGradient(listOf(lerp(surface, panel, visible), surface),
                startY = edge, endY = edge + 240.dp.toPx()))
        }
    }) {
        val width = minOf(maxWidth, tokens.maxContent) - gutter * 2
        val columns = if (albums) albumColumns(width, 165.dp * scale)
            else if (width >= 680.dp * scale) 2 else 1
        val rowModifier = Modifier.widthIn(max = tokens.maxContent).fillMaxWidth().padding(horizontal = gutter)
        LazyColumn(Modifier.fillMaxSize().testTag(if (stacked) "artist-scroll" else "artist-wide-scroll"),
            state = browser.list, horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(bottom = inset + gutter)) {
            item(key = "hero") { header() }
            if (stacked) item(key = "intro") {
                Column(rowModifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!detail.biography.isNullOrBlank()) Column { ArtistBiography(detail.biography, compact = true) }
                    ArtistActions(s, detail, source)
                }
            }
            item(key = "tabs") {
                ArtistTabs(albums, rowModifier.padding(top = if (stacked) 12.dp else 16.dp, bottom = 12.dp)) {
                    browser.showReleases = it
                }
            }
            if (albums) {
                val rows = releases.items.chunked(columns)
                itemsIndexed(rows, key = { _, row -> "album/${row.first().id}" }) { _, row ->
                    AlbumGalleryRow(row, columns, (width - 16.dp * (columns - 1)) / columns,
                        rowModifier.padding(bottom = 20.dp), showArtists = false, open = s::openAlbum)
                }
                item(key = "more/${releases.offset}") {
                    LaunchedEffect(releases, releases.offset) { if (!releases.failed) releases.loadMore() }
                    Box(rowModifier, contentAlignment = Alignment.Center) {
                        when {
                            releases.failed -> StatusLine("加载失败") { scope.launch { releases.loadMore() } }
                            !releases.complete -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp))
                            releases.items.isEmpty() -> Label("暂无专辑", muted = true)
                        }
                    }
                }
            } else {
                val rows = detail.tracks.chunked(columns)
                itemsIndexed(rows, key = { index, row -> "track/$index/${row.first().id}" }) { rowIndex, row ->
                    Row(rowModifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEachIndexed { index, song ->
                            ArtistSong(s, song, rowIndex * columns + index + 1, source, tokens.size == SizeClass.Compact, Modifier.weight(1f)) {
                                s.selectSong(song, detail.tracks, source)
                            }
                        }
                        if (row.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
                if (detail.tracks.isEmpty()) item { Label("暂无热门歌曲", muted = true, modifier = rowModifier) }
            }
        }
    }
}

@Composable
private fun ArtistTabs(albums: Boolean, modifier: Modifier, choose: (Boolean) -> Unit) {
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("热门歌曲", "专辑").forEachIndexed { index, title ->
            val selected = albums == (index == 1)
            val colors = MaterialTheme.colorScheme
            Column(Modifier.clip(RoundedCornerShape(10.dp))
                .testTag(if (index == 0) "artist-songs-tab" else "artist-releases-tab")
                .selectable(selected, role = Role.Tab) { choose(index == 1) }
                .padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                    Label(title, MaterialTheme.typography.titleLarge,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                }
                val width by animateDpAsState(if (selected) 34.dp else 0.dp, MaterialTheme.motionScheme.fastSpatialSpec())
                Spacer(Modifier.size(width.coerceAtLeast(0.dp), 4.dp).background(colors.primary, CircleShape))
            }
        }
    }
}

internal data class ArtistPhotoColors(val seed: Color, val panel: Color)

internal fun artistPhotoColors(palette: AmbientPalette, dark: Boolean, style: PaletteStyle = PaletteStyle.Cmf): ArtistPhotoColors {
    val primary = palette.resolve(dark, style).roles.primaryPalette
    return ArtistPhotoColors(Color(primary.tone(55)), Color(primary.tone(if (dark) 19 else 92)))
}

@Composable
private fun ArtistHeader(s: PlayerState, detail: CatalogDetail, photo: String?, source: String, tokens: IeyDensityTokens,
    photoColors: ArtistPhotoColors?, onPalette: (AmbientPalette) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val artist = detail.entry
    val sleeve = Sleeve(artist.id, photo)
    var coverAspect by remember(sleeve) { mutableFloatStateOf(if (photo == detail.portraitUrl) 1f else 16f / 13f) }
    val panel by animateColorAsState(photoColors?.panel ?: colors.surfaceContainer)
    BoxWithConstraints(Modifier.fillMaxWidth().background(panel).testTag("artist-header")) {
        val hasPhoto = !sleeve.url.isNullOrBlank()
        val photoHeight = if (hasPhoto) minOf(300.dp, maxWidth * .34f, maxWidth * .48f / coverAspect) else 0.dp
        val photoWidth = photoHeight * coverAspect
        val feather = headerFeather(photoWidth)
        val gutter = tokens.gutter + ((maxWidth - tokens.maxContent) / 2).coerceAtLeast(0.dp)
        val bridge = lerp(panel, photoColors?.seed ?: panel, if (s.dark) .36f else .24f)
        if (hasPhoto) {
            FeatheredHeaderCover(photoWidth, panel, bridge) { image ->
                Artwork(sleeve, image.testTag("catalog-portrait"), radius = 0.dp, decodePixels = 1024,
                    cropArtistMatte = true, previewUrl = detail.portraitUrl,
                    onAspectRatio = { coverAspect = it }, onPalette = onPalette)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(end = photoWidth + feather)
                .heightIn(min = if (hasPhoto) photoHeight else 160.dp)
                .padding(start = gutter, end = tokens.gutter, top = if (LocalToolbarNavigation.current) 24.dp else DetailBackSize + DetailBackInset * 2 + 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            ArtistName(artist.name)
            ArtistBiography(detail.biography)
            Spacer(Modifier.height(12.dp))
            ArtistActions(s, detail, source)
        }
        HeaderBack(s)
    }
}

private fun headerFeather(photoWidth: Dp) = photoWidth * .38f

@Composable
internal fun BoxWithConstraintsScope.FeatheredHeaderCover(photoWidth: Dp, panel: Color, bridge: Color,
    image: @Composable (Modifier) -> Unit) {
    val feather = headerFeather(photoWidth)
    val photoStart = 1f - (photoWidth + feather) / maxWidth
    Spacer(Modifier.matchParentSize().background(Brush.horizontalGradient(
        0f to panel, photoStart * .38f to panel, photoStart to bridge, 1f to bridge,
    )))
    Box(Modifier.matchParentSize().wrapContentWidth(Alignment.End).width(photoWidth + feather)
        .artworkFade(ArtworkFade.PortraitLeft, bridge, sourceLeft = feather), contentAlignment = Alignment.TopEnd) {
        image(Modifier.width(photoWidth).fillMaxHeight())
    }
    // Ease the vertical tint independently of the horizontal fade. Keep the
    // photo sharp throughout and meet the song list at exactly the panel color.
    Spacer(Modifier.matchParentSize().drawWithCache {
        val stops = Array(33) { i ->
            val t = i / 32f
            val opacity = t * t * (3f - 2f * t)
            (.34f + .66f * t) to panel.copy(alpha = opacity * opacity)
        }
        val wash = Brush.verticalGradient(*stops)
        onDrawBehind { drawRect(wash) }
    })
}

@Composable
internal fun ArtistActions(s: PlayerState, detail: CatalogDetail, source: String) {
    val current = s.queueSource == source
    val playing = current && s.playing
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (detail.tracks.isNotEmpty()) Button(onClick = {
            if (current) s.togglePlayback() else s.play(detail.tracks.first(), detail.tracks, source)
        }, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiary,
            contentColor = MaterialTheme.colorScheme.onTertiary,
        )) {
            Symbol(if (playing) Glyph.Pause else Glyph.Play, Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (playing) "暂停" else "播放热门歌曲")
        }
        SaveCatalogButton(s, SavedMedia.Artists, detail.entry)
        MusicLinkButton(s, MusicLinkKind.Artist, detail.entry.id, detail.entry.name)
    }
}

@Composable
private fun ArtistName(name: String) {
    Text(name, style = MaterialTheme.typography.displayMedium
        .copy(fontWeight = FontWeight.Bold))
}

@Composable
internal fun ArtistBiography(biography: String?, compact: Boolean = false) {
    if (biography.isNullOrBlank()) return
    var overflow by remember(biography) { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(6.dp))
    Text(
        biography.trim(), Modifier.testTag("artist-bio"), style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface, maxLines = if (compact) 2 else 3, overflow = TextOverflow.Ellipsis,
        onTextLayout = { overflow = it.hasVisualOverflow },
    )
    if (overflow) TextButton(onClick = { open = true }) { Text("完整简介") }
    if (open) DetailOptions("歌手简介", "关闭", { open = false }) {
        Text(biography, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ArtistSong(s: PlayerState, track: TrackSummary, rank: Int, source: String, compact: Boolean, modifier: Modifier, play: () -> Unit) {
    val current = s.track?.id == track.id
    val base = if (current) currentSongColor() else Color.Transparent
    val sleeve = track.sleeve
    SongActions(s, track, modifier) { openMenu ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(base)
                .artCombinedClickable(sleeve, openMenu, onClick = play)
                .heightIn(min = 72.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!compact && current) Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) {
                TrackSignal(s.playing, s.reduced)
            } else if (!compact) Label(rank.toString(), MaterialTheme.typography.labelLarge, muted = true, modifier = Modifier.width(20.dp))
            SongCover(s, sleeve, Modifier.size(if (compact) 44.dp else 52.dp), source, signal = compact)
            Column(Modifier.weight(1f)) {
                TrackTitle(track.name, current, maxLines = if (compact) 2 else 1)
                val album = track.album.trim()
                if (album.isNotEmpty() && !album.equals(track.name.trim(), ignoreCase = true)) {
                    Label(album, MaterialTheme.typography.bodySmall, muted = true)
                }
            }
            if (!compact) TimeLabel(track.seconds)
            SongActionButton(track, openMenu)
        }
    }
}

private fun albumColumns(width: Dp, minimum: Dp) =
    ((width + 16.dp) / (minimum + 16.dp)).toInt().coerceIn(if (width >= 296.dp) 2 else 1, 6)

@Composable
internal fun SharedTransitionScope.AlbumGallery(releases: List<CatalogEntry>, showArtists: Boolean = false,
    minTileWidth: Dp = 165.dp, open: (CatalogEntry) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = albumColumns(maxWidth, minTileWidth * LocalDensity.current.fontScale.coerceAtLeast(1f))
        val cellWidth = (maxWidth - 16.dp * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
            releases.chunked(columns).forEach { row ->
                AlbumGalleryRow(row, columns, cellWidth, Modifier.fillMaxWidth(), showArtists, open)
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.AlbumGalleryRow(row: List<CatalogEntry>, columns: Int, width: Dp,
    modifier: Modifier, showArtists: Boolean, open: (CatalogEntry) -> Unit) {
    val style = MaterialTheme.typography.titleMedium
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val labelWidth = with(LocalDensity.current) { (width - 8.dp).roundToPx().coerceAtLeast(1) }
    val lines = remember(row, labelWidth, style, measure) {
        if (row.any { measure.measure(it.name, style, constraints = Constraints(maxWidth = labelWidth)).lineCount > 1 }) 2 else 1
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        row.forEach { release -> AlbumTile(release, Modifier.weight(1f), lines, showArtists, open) }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
internal fun SharedTransitionScope.AlbumTile(release: CatalogEntry, modifier: Modifier, titleLines: Int,
    showArtists: Boolean, open: (CatalogEntry) -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .artClickable(Sleeve(release.id, release.coverUrl)) { open(release) }
    ) {
        Artwork(Sleeve(release.id, release.coverUrl),
            sharedArt("album-art/${release.id}").fillMaxWidth().aspectRatio(1f).testTag("release-art-${release.id}"),
            radius = 12.dp, listTint = true)
        BalancedText(release.name, MaterialTheme.typography.titleMedium, MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
            minLines = titleLines, maxLines = 2)
        if (showArtists && release.artists.isNotEmpty()) Label(release.artists.joinToString(" / "),
            MaterialTheme.typography.bodyMedium, muted = true, modifier = Modifier.padding(horizontal = 4.dp))
        val metadata = remember(release.publishedMs, release.trackCount) {
            listOfNotNull(
                release.publishedMs?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).year.toString() },
                release.trackCount?.takeIf { it > 0 }?.let { "$it 首" },
            ).joinToString("　")
        }
        if (metadata.isNotEmpty()) Label(metadata, MaterialTheme.typography.bodySmall, muted = true, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

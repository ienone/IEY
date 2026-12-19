package studio.iey.feature

import androidx.compose.animation.core.animateDpAsState

import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.ceil
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.time.Instant
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import studio.iey.data.*
import studio.iey.navigation.ArtistSection
import studio.iey.navigation.ArtistBrowse
import studio.iey.navigation.behindPanel
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedTransitionScope.ArtistPage(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse,
    tokens: IeyDensityTokens, dockInset: Dp) {
    val phone = tokens.size == SizeClass.Compact
    val photo = if (phone || s.squareArtistPhoto) detail.portraitUrl ?: detail.entry.coverUrl else detail.entry.coverUrl
    var palette by remember(detail.entry.id, photo) { mutableStateOf<AmbientPalette?>(null) }
    val photoColors = palette?.let { artistPhotoColors(it, s.dark, LocalPaletteStyle.current) }
    val colors = collectionColors(palette, s.dark)
    val scope = rememberCoroutineScope()
    val select: (ArtistSection) -> Unit = { scope.launch { browser.select(it, s.reduced) } }
    SurfaceTheme(colors) {
        val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(state = browser.header, snapAnimationSpec = null)
        val pager = browser.pager
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        DisposableEffect(pager) {
            // A navigation away can cancel a drag between two anchors.
            onDispose {
                if (browser.pager === pager && pager.offset != pager.anchors.positionOf(pager.currentValue)) {
                    browser.show(pager.currentValue)
                }
            }
        }
        // Desktop lists decline wheel events at their bounds. Give those events a
        // scrollable parent so the app bar still receives nested pre/post scroll.
        val wheelFallback = if (LocalMobileUi.current) Modifier else Modifier.scrollable(
            rememberScrollableState { delta -> browser.lists.getValue(pager.currentValue).dispatchRawDelta(delta) },
            Orientation.Vertical, reverseDirection = true,
        )
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("artist-pager")
            .semantics {
                val step = if (rtl) -1 else 1
                ArtistSection.entries.getOrNull(pager.currentValue.ordinal - step)?.let { pageLeft { select(it); true } }
                ArtistSection.entries.getOrNull(pager.currentValue.ordinal + step)?.let { pageRight { select(it); true } }
            }
            .nestedScroll(behavior.nestedScrollConnection)
            .then(wheelFallback)
            .anchoredDraggable(pager, Orientation.Horizontal)) {
            val width = constraints.maxWidth
            val anchors = remember(width) {
                DraggableAnchors { ArtistSection.entries.forEach { it at -it.ordinal * width.toFloat() } }
            }
            SideEffect { if (pager.anchors != anchors) pager.updateAnchors(anchors, pager.targetValue) }
            if (phone || maxWidth < 660.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                CompactArtistPage(s, detail, browser, select, photo, tokens, dockInset, photoColors) { palette = it }
            } else WideArtistPage(s, detail, browser, browser.pager.currentValue, select, tokens, dockInset, photo, photoColors) { palette = it }
        }
    }
}

// Measure the shared header once above the sliding content. Vertical drags from either
// region collapse it before scrolling the active list, including on short album pages.
@Composable
internal fun SharedTransitionScope.ArtistSections(
    s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse, select: (ArtistSection) -> Unit,
    tokens: IeyDensityTokens, inset: Dp, collapsed: Dp, stacked: Boolean, panel: Color? = null,
    intro: @Composable () -> Unit,
) {
    val section = browser.pager.currentValue
    val header = browser.header
    val bar = with(LocalDensity.current) { collapsed.roundToPx() }
    val covered by remember(header) {
        derivedStateOf { header.heightOffsetLimit < 0f && header.heightOffset.roundToInt() <= header.heightOffsetLimit }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        Layout(content = {
            Column(Modifier.fillMaxWidth().behindPanel(covered).onSizeChanged {
                header.heightOffsetLimit = (bar - it.height).coerceAtMost(0).toFloat()
                header.heightOffset = header.heightOffset.coerceIn(header.heightOffsetLimit, 0f)
            }.scrollable(browser.lists.getValue(section), Orientation.Vertical, reverseDirection = true),
                horizontalAlignment = Alignment.CenterHorizontally) {
                intro()
                val surface = MaterialTheme.colorScheme.surface
                val strip = if (panel == null) Modifier else Modifier.background(Brush.verticalGradient(listOf(panel, surface)))
                Box(Modifier.fillMaxWidth().then(strip), contentAlignment = Alignment.Center) {
                    ArtistTabs(section, Modifier.widthIn(max = tokens.maxContent).fillMaxWidth()
                        .padding(horizontal = tokens.gutter).padding(top = if (stacked) 12.dp else 16.dp, bottom = 12.dp), select)
                }
            }
            Box(Modifier.fillMaxSize().clipToBounds()) {
                ArtistPages(browser, width) { page ->
                    ArtistContent(s, detail, browser, page, tokens, inset, stacked)
                }
            }
        }) { children, bounds ->
            val top = children[0].measure(bounds.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            val y = header.heightOffset.roundToInt().coerceIn((bar - top.height).coerceAtMost(0), 0)
            val edge = top.height + y
            val body = children[1].measure(Constraints.fixed(bounds.maxWidth, (bounds.maxHeight - edge).coerceAtLeast(1)))
            layout(bounds.maxWidth, bounds.maxHeight) {
                // Keep measuring for reverse scroll, but remove covered controls from hit testing.
                if (edge > bar) top.place(0, y)
                body.place(0, edge)
            }
        }
    }
}

@Composable
private fun ArtistPages(browser: ArtistBrowse, width: Int, content: @Composable (ArtistSection) -> Unit) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    val visible by remember(browser, width) {
        derivedStateOf { browser.position(width).let { it.toInt()..ceil(it).toInt() } }
    }
    for (index in visible) key(index) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationX = direction * (index - browser.position(width)) * width
        }) { content(ArtistSection.entries[index]) }
    }
}

@Composable
private fun SharedTransitionScope.WideArtistPage(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse, section: ArtistSection,
    select: (ArtistSection) -> Unit, tokens: IeyDensityTokens, dockInset: Dp, photo: String?, photoColors: ArtistPhotoColors?,
    onPalette: (AmbientPalette) -> Unit) {
    Box(Modifier.fillMaxSize()) {
        val panel by animateColorAsState(photoColors?.panel ?: MaterialTheme.colorScheme.surfaceContainer)
        ArtistSections(s, detail, browser, select, tokens, dockInset, 56.dp, stacked = false, panel = panel) {
            ArtistHeader(s, detail, photo, "artist/${detail.entry.id}", tokens, panel, photoColors, onPalette)
        }
        val pinned by remember(browser) { derivedStateOf { browser.header.collapsedFraction >= .99f } }
        val scope = rememberCoroutineScope()
        AnimatedVisibility(pinned, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Surface(color = photoColors?.toolbar ?: MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface) {
                Row(Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = tokens.maxContent).fillMaxWidth().heightIn(min = 56.dp)
                    .padding(start = if (LocalToolbarNavigation.current || LocalSpaciousWindow.current) tokens.gutter else DetailBackInset, end = tokens.gutter)
                    .testTag("artist-pinned-bar"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailBack(s)
                    Row(Modifier.weight(1f).clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "回到页首") { scope.launch { browser.returnToTop(section) } }
                        .heightIn(min = 48.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccountAvatar(detail.portraitUrl ?: detail.entry.coverUrl, Modifier.size(34.dp), 18.dp)
                        MovingLabel(detail.entry.name, MaterialTheme.typography.titleMedium)
                    }
                    ArtistSectionMenu(browser, section, select)
                }
            }
        }
    }
}

@Composable
internal fun ArtistSectionMenu(browser: ArtistBrowse, section: ArtistSection, select: (ArtistSection) -> Unit,
    iconOnly: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val current = section.title
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("artist-section-menu")
            .semantics { contentDescription = "$current，切换分区" }, contentPadding = PaddingValues(horizontal = 10.dp)) {
            if (!iconOnly) Text(current, maxLines = 1)
            Symbol(Glyph.Down, Modifier.size(if (iconOnly) 24.dp else 16.dp))
        }
        IeyMenu(expanded = open, onDismissRequest = { open = false }) {
            ArtistSection.entries.forEachIndexed { index, target ->
                IeyMenuItem(text = { Text(target.title) }, modifier = Modifier.testTag("artist-jump-$index"), onClick = {
                    open = false
                    if (target == section) browser.lists.getValue(target).requestScrollToItem(0)
                    else select(target)
                })
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.ArtistContent(s: PlayerState, detail: CatalogDetail, browser: ArtistBrowse, section: ArtistSection,
    tokens: IeyDensityTokens, inset: Dp, stacked: Boolean) {
    val gutter = tokens.gutter
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val releases = browser.releases
    val albums = section == ArtistSection.Albums
    val all = section == ArtistSection.All
    val list = browser.lists.getValue(section)
    val songs = browser.songs
    val scope = rememberCoroutineScope()
    val source = "artist/${detail.entry.id}"
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val width = minOf(maxWidth, tokens.maxContent) - gutter * 2
        val columns = if (albums) albumColumns(width, 165.dp * scale)
            else if (width >= 680.dp * scale) 2 else 1
        val rowModifier = Modifier.widthIn(max = tokens.maxContent).fillMaxWidth().padding(horizontal = gutter)
        if (!albums && s.queueSource == (if (all) "$source/all" else source)) {
            LocateSong(list, if (all) songs.items else detail.tracks, 0, columns, if (all) songs else null)
        }
        LazyColumn(Modifier.fillMaxSize().testTag(if (stacked) "artist-scroll" else "artist-wide-scroll"),
            state = list, horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(bottom = inset + gutter)) {
            if (albums) {
                val rows = releases.items.gridRows(columns)
                itemsIndexed(rows, key = { _, row -> "album/${row.first().id}" }) { _, row ->
                    AlbumGalleryRow(row, columns, (width - 16.dp * (columns - 1)) / columns,
                        rowModifier.padding(bottom = 20.dp), showArtists = false, open = s::openAlbum)
                }
            } else {
                val tracks = if (all) songs.items else detail.tracks
                val rows = tracks.gridRows(columns)
                itemsIndexed(rows, key = { index, row -> "track/$index/${row.first().id}" }) { rowIndex, row ->
                    TileRow(row, columns, 16.dp, rowModifier.padding(bottom = 4.dp)) { index, song, cell ->
                        DetailTrack(s, song, rowIndex * columns + index, tracks, if (all) "$source/all" else source, tokens.size == SizeClass.Compact, cell)
                    }
                }
                if (!all && tracks.isEmpty()) item { Label("暂无热门歌曲", muted = true, modifier = rowModifier) }
            }
            val page = if (albums) releases else songs
            if (albums || all) item(key = "more/${page.offset}") {
                LaunchedEffect(page, page.offset) { if (!page.failed) page.loadMore() }
                Box(rowModifier, contentAlignment = Alignment.Center) {
                    when {
                        page.failed -> StatusLine("加载失败") { scope.launch { page.loadMore() } }
                        !page.complete -> BusyIndicator(Modifier.padding(12.dp).size(24.dp))
                        page.items.isEmpty() -> Label(if (albums) "暂无专辑" else "暂无歌曲", muted = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistTabs(section: ArtistSection, modifier: Modifier, choose: (ArtistSection) -> Unit) {
    BoxWithConstraints(modifier) {
        val strip = rememberTabScroll(section.ordinal, ArtistSection.entries.size)
        val tight = maxWidth < 290.dp * LocalDensity.current.fontScale
        val style = if (tight) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge
        // Only intercept horizontal swipes when large text actually overflows the strip.
        Row(Modifier.horizontalScroll(strip, enabled = strip.maxValue > 0).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(if (tight) 2.dp else 8.dp)) {
            ArtistSection.entries.forEach { target ->
                val selected = section == target
                val colors = MaterialTheme.colorScheme
                Column(Modifier.clip(RoundedCornerShape(10.dp))
                    .testTag(target.tag)
                    .selectable(selected, role = Role.Tab) { choose(target) }
                    .padding(horizontal = if (tight) 4.dp else 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                        Label(target.title, style,
                            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    }
                    val width by animateDpAsState(if (selected) 34.dp else 0.dp, MaterialTheme.motionScheme.fastSpatialSpec())
                    Spacer(Modifier.size(width.coerceAtLeast(0.dp), 4.dp).background(colors.primary, CircleShape))
                }
            }
        }
    }
}

internal data class ArtistPhotoColors(val seed: Color, val panel: Color, val toolbar: Color)

internal fun artistPhotoColors(palette: AmbientPalette, dark: Boolean, style: PaletteStyle = PaletteStyle.Cmf): ArtistPhotoColors {
    val roles = palette.resolve(dark, style).roles
    val primary = roles.primaryPalette
    val panel = Color(primary.tone(if (dark) 19 else 92))
    // Keep the artist hue even when high-contrast mode makes the list surface pure black.
    val neutral = Color(roles.neutralPalette.tone(if (dark) 10 else 94))
    return ArtistPhotoColors(Color(primary.tone(55)), panel, lerp(neutral, panel, .60f))
}

@Composable
private fun ArtistHeader(s: PlayerState, detail: CatalogDetail, photo: String?, source: String, tokens: IeyDensityTokens,
    panel: Color, photoColors: ArtistPhotoColors?, onPalette: (AmbientPalette) -> Unit) {
    val artist = detail.entry
    val sleeve = Sleeve(artist.id, photo)
    var coverAspect by remember(sleeve) { mutableFloatStateOf(if (photo == detail.portraitUrl) 1f else 16f / 13f) }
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
        if (!LocalToolbarNavigation.current) {
            val inset = if (LocalSpaciousWindow.current) gutter else DetailBackInset
            Box(Modifier.padding(start = inset, top = DetailBackInset)) { DetailBack(s) }
        }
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
    val spread = LocalMobileUi.current && !LocalSpaciousWindow.current
    Box(Modifier.fillMaxWidth().testTag("artist-actions"), contentAlignment = if (spread) Alignment.Center else Alignment.CenterStart) {
        CollectionActions(spread = spread) { width ->
            if (detail.tracks.isNotEmpty()) CollectionPlayback(s, detail.tracks, source, "热门歌曲", startLabel = "播放热门歌曲",
                available = width - if (s.repository is studio.iey.data.SavedCatalogRepository) 56.dp else 0.dp)
            SaveCatalogButton(s, SavedMedia.Artists, detail.entry)
            MusicLinkButton(s, MusicLinkKind.Artist, detail.entry.id, detail.entry.name)
        }
    }
}

@Composable
private fun ArtistName(name: String) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = if (maxWidth < 360.dp * LocalDensity.current.fontScale)
            MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displayMedium
        HoverLabel(name, style.copy(fontWeight = FontWeight.Bold), maxLines = 2)
    }
}

@Composable
internal fun ArtistBiography(biography: String?, compact: Boolean = false) {
    if (biography.isNullOrBlank()) return
    DescriptionPreview(
        title = "歌手简介", text = biography.trim(), maxLines = if (compact) 2 else 3,
        style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 6.dp).testTag("artist-bio"),
    )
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
            releases.gridRows(columns).forEach { row ->
                AlbumGalleryRow(row, columns, cellWidth, Modifier.fillMaxWidth(), showArtists, open)
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.AlbumGalleryRow(row: List<CatalogEntry>, columns: Int, width: Dp,
    modifier: Modifier, showArtists: Boolean, open: (CatalogEntry) -> Unit) {
    val style = MaterialTheme.typography.titleSmall
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val labelWidth = with(LocalDensity.current) { (width - 8.dp).roundToPx().coerceAtLeast(1) }
    val lines = remember(row, labelWidth, style, measure) {
        if (row.any { measure.measure(it.name, style, constraints = Constraints(maxWidth = labelWidth)).lineCount > 1 }) 2 else 1
    }
    TileRow(row, columns, 16.dp, modifier) { _, release, cell ->
        AlbumTile(release, cell, lines, showArtists, balanceTitle = lines > 1, open = open)
    }
}

@Composable
internal fun SharedTransitionScope.AlbumTile(release: CatalogEntry, modifier: Modifier, titleLines: Int,
    showArtists: Boolean, balanceTitle: Boolean = true, open: (CatalogEntry) -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp))
            .artClickable(Sleeve(release.id, release.coverUrl)) { open(release) }
    ) {
        Artwork(Sleeve(release.id, release.coverUrl),
            sharedArt("album-art/${release.id}").fillMaxWidth().aspectRatio(1f).testTag("release-art-${release.id}"),
            radius = 14.dp, listTint = true)
        val title = Modifier.padding(start = 4.dp, end = 4.dp, top = 7.dp)
        // The gallery has already measured every title in a single-line row.
        if (balanceTitle) BalancedText(release.name, MaterialTheme.typography.titleSmall, MaterialTheme.colorScheme.onSurface,
            modifier = title, minLines = titleLines, maxLines = 2)
        else HoverLabel(release.name, MaterialTheme.typography.titleSmall, modifier = title.fillMaxWidth(), maxLines = 2)
        if (showArtists && release.artists.isNotEmpty()) HoverLabel(release.artists.joinToString(" / "),
            MaterialTheme.typography.bodySmall, muted = true, modifier = Modifier.padding(horizontal = 4.dp))
        val metadata = remember(release.publishedMs, release.trackCount) {
            listOfNotNull(
                release.publishedMs?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).year.toString() },
                release.trackCount?.takeIf { it > 0 }?.let { "$it 首" },
            ).joinToString("　")
        }
        if (metadata.isNotEmpty()) Label(metadata, MaterialTheme.typography.bodySmall, muted = true, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

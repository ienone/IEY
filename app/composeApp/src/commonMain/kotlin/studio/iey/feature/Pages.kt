@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.graphics.shapes.Morph
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import kotlinx.coroutines.flow.filterNot
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.Pages(
    visit: PageVisit,
    s: PlayerState,
    t: IeyDensityTokens,
    dockInset: Dp,
) {
    CompositionLocalProvider(LocalPageVisit provides visit) { PageContent(visit, s, t, dockInset) }
}

internal val LocalPageVisit = staticCompositionLocalOf<PageVisit?> { null }

@Composable
internal fun RestoreSource(restore: (String) -> Unit) {
    val visit = LocalPageVisit.current ?: return
    val source = visit.restoreSource ?: return
    LaunchedEffect(visit, source) {
        restore(source)
        visit.restoreSource = null
    }
}

@Composable
internal fun LocateSong(
    state: androidx.compose.foundation.lazy.LazyListState, tracks: List<TrackSummary>, header: Int,
    columns: Int = 1, page: CatalogPage<TrackSummary>? = null,
) {
    val visit = LocalPageVisit.current ?: return
    val target = visit.locate ?: return
    if (visit.restoreSource != null || tracks.isEmpty()) return
    LaunchedEffect(target, state, tracks, header, columns, page?.loading, page?.failed) {
        val index = visit.sourceIndex.takeIf { tracks.getOrNull(it)?.id == target }
            ?: tracks.indexOfFirst { it.id == target }
        if (index >= 0) state.scrollToItem(index / columns + header)
        else if (page != null && !page.complete && tracks.size <= visit.sourceIndex) {
            if (!page.loading && !page.failed) page.loadMore()
            return@LaunchedEffect
        }
        visit.locate = null
    }
}

@Composable
private fun SharedTransitionScope.PageContent(visit: PageVisit, s: PlayerState, t: IeyDensityTokens, dockInset: Dp) {
    when (visit) {
        is PageVisit.Settings -> SettingsPage(s, visit, t, dockInset)
        is PageVisit.Profile -> ListenerPage(s, t, dockInset)
        is PageVisit.Person -> UserProfilePage(s, visit, t, dockInset)
        is PageVisit.Daily -> DailyRecommendationPage(s, t, dockInset)
        is PageVisit.Plaza -> PlaylistDiscoveryPage(s, t, dockInset, visit.browser)
        is PageVisit.Saved -> SavedMediaPage(s, visit.media, t, dockInset)
        is PageVisit.Stats -> ListeningStatsPage(s, t, dockInset)
        is PageVisit.Device -> DeviceCollectionPage(s, t, dockInset)
        is PageVisit.Remote -> RemoteCollectionPage(s, t, visit, dockInset)
        is PageVisit.Collection -> CollectionPage(s, t, liked = visit.liked, inset = dockInset)
        is PageVisit.Search -> SearchPage(s, t, dockInset)
        is PageVisit.UserPlaylists -> SavedPlaylistsPage(s, t, dockInset)
        is PageVisit.Artist -> ArtistDetailPage(s, t, visit.browser, dockInset)
        is PageVisit.Playlist -> PlaylistDetailPage(s, t, visit, dockInset)
        is PageVisit.Album -> AlbumPage(s, t, visit, dockInset)
        is PageVisit.Discover -> DiscoverPage(s, t, dockInset)
        is PageVisit.NewSongs -> NewSongsPage(s, t, dockInset)
        is PageVisit.Home -> {
            val compact = t.size == SizeClass.Compact
            val scroll = rememberScrollState()
            Column(
                Modifier.widthIn(max = t.maxContent).fillMaxWidth()
                    .testTag("home-scroll")
                    .verticalScroll(scroll)
                    .padding(horizontal = t.gutter)
                    .padding(top = t.homeTopPadding, bottom = t.gutter + dockInset),
                verticalArrangement = Arrangement.spacedBy(
                    if (compact) 16.dp else 20.dp
                ),
            ) {
                if (compact && LocalWindowDragArea.current == null)
                    SearchHeader(s, compact, sharedArt("search-surface"), sharedArt("inbox-button"))
                HomePage(s, t, scroll)
            }
        }
    }
}

@Composable
internal fun SearchHeader(s: PlayerState, compact: Boolean, pillModifier: Modifier = Modifier, inboxModifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val searching = !compact && s.stack.lastOrNull() == Tab.Search.name
    val inlineTabs = searching && LocalMobileUi.current && !LocalSpaciousWindow.current
    Row(
        Modifier.widthIn(max = if (inlineTabs) 1040.dp else Dp.Unspecified).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (inlineTabs && s.stack.size > 1) DetailBack(s)
        Box(Modifier.weight(1f)) {
            if (searching) {
                SearchInput(s, Modifier.widthIn(max = 480.dp).fillMaxWidth().testTag("search-pill"))
            } else {
                Surface(
                    onClick = s::openSearch,
                    modifier =
                        pillModifier.widthIn(max = if (compact) Dp.Unspecified else 480.dp)
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("search-pill"),
                    shape = CircleShape,
                    color = cs.surfaceContainerHigh,
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Symbol(Glyph.Search, Modifier.size(20.dp), cs.onSurfaceVariant)
                        Label("搜索音乐", MaterialTheme.typography.bodyLarge, muted = true, modifier = Modifier.weight(1f))
                        val keyboard = LocalPlaybackKeyboard.current
                        if (!compact && keyboard != null) {
                            Label("${keyboard.modifierLabel} K", MaterialTheme.typography.labelMedium, muted = true)
                        }
                    }
                }
            }
        }
        if (!inlineTabs && s.repository is studio.iey.data.CompanionRepository) InboxButton(s, inboxModifier)
        if (inlineTabs) Box(Modifier.weight(1.35f)) { SearchFacetTabs(s) }
    }
}

@Composable
internal fun PageTitle(title: String, s: PlayerState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DetailBack(s)
        Label(title, MaterialTheme.typography.headlineLarge)
    }
}

@Composable
internal fun SectionTitle(
    name: String,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleLarge,
    modifier: Modifier = Modifier,
    action: () -> Unit,
) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = action)
            .heightIn(min = 48.dp)
            .padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Label(name, style, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
        Symbol(Glyph.Forward, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SharedTransitionScope.sharedArt(key: String): Modifier {
    val motion = MaterialTheme.motionScheme
    val shortTabMotion = LocalShortTabMotion.current && motionEnabled
    val interactive = LocalInteractiveRoute.current
    // A title can wrap differently on each page. Keep both layouts on their own
    // surfaces while a single copy of the cover travels between them.
    if (interactive && key.startsWith("title")) return Modifier
    val shared = rememberSharedContentState(key)
    val visibility = LocalNavAnimatedContentScope.current
    if (key == "inbox-button") {
        // A second fading copy would double the icon and badge during tab switches.
        return Modifier.sharedElement(shared, visibility,
            boundsTransform = { _, _ -> if (shortTabMotion) tween(TabTravelMillis) else motion.defaultSpatialSpec() })
    }
    if (interactive && key != "search-surface") {
        return Modifier.sharedElement(shared, visibility,
            boundsTransform = { _, _ -> tween(RouteTravelMillis, easing = androidx.compose.animation.core.LinearEasing) })
    }
    return Modifier.sharedBounds(shared, visibility,
        boundsTransform = { _, _ -> if (shortTabMotion) tween(TabTravelMillis) else motion.defaultSpatialSpec() },
        enter = if (shortTabMotion) pageEnter() else fadeIn(motion.defaultEffectsSpec()),
        exit = if (shortTabMotion) pageExit() else fadeOut(motion.defaultEffectsSpec()),
    )
}

@Composable
internal fun TrackRows(
    songs: List<TrackSummary>,
    s: PlayerState,
    t: IeyDensityTokens,
    sequence: List<TrackSummary> = songs,
    wideColumns: Boolean = false,
    source: String? = null,
    segmented: Boolean = t.size != SizeClass.Compact,
    onChoose: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(if (segmented) 2.dp else 0.dp)) {
        songs.forEachIndexed { index, song ->
            key(index, song.id) {
                TrackRow(index, s, t, sequence, source, index == 0, index == songs.lastIndex, wideColumns, segmented, onChoose)
            }
        }
    }
}

private val coverMorph by lazy { Morph(MaterialShapes.Square, MaterialShapes.Cookie7Sided) }

@Composable
private fun playbackShape(current: Boolean): Shape {
    val progress = rowProgress(current, MaterialTheme.motionScheme.fastSpatialSpec())
        ?: return MaterialShapes.Square.toShape()
    return remember(progress) {
        GenericShape { size, _ ->
            val path = coverMorph.toPath(progress.value.coerceIn(0f, 1f))
            path.transform(Matrix().apply { scale(size.width, size.height) })
            addPath(path)
        }
    }
}

// Components painting their own hover feedback still forward presses, drags and keyboard focus to Material.
@Composable
internal fun rememberWithoutHoverIndication(source: MutableInteractionSource): MutableInteractionSource =
    remember(source) {
        object : MutableInteractionSource by source {
            override val interactions = source.interactions.filterNot { it is HoverInteraction }
        }
    }

@Composable
internal fun SongCover(s: PlayerState, sleeve: Sleeve, modifier: Modifier, source: String?,
    preview: Boolean? = null, signal: Boolean = false, onClick: (() -> Unit)? = null,
    clickLabel: String? = null, current: Boolean = s.track?.id == sleeve.id) {
    val playing = current && s.playing
    val shape = playbackShape(current)
    val interactions = if (preview == null || onClick != null) remember { MutableInteractionSource() } else null
    val showPreview = preview ?: interactions!!.collectIsHoveredAsState().value
    Box(modifier.then(if (onClick != null) Modifier.clip(shape).clickable(
        interactionSource = if (preview == false) interactions else rememberWithoutHoverIndication(checkNotNull(interactions)),
        indication = artRipple(sleeve),
        role = Role.Button, onClickLabel = clickLabel, onClick = onClick) else Modifier).testTag("song-cover-${sleeve.id}")
        .then(if (onClick == null && interactions != null) Modifier.hoverable(interactions) else Modifier),
        contentAlignment = Alignment.BottomEnd) {
        Artwork(sleeve, Modifier.matchParentSize(), shape = shape, listTint = true)
        if (showPreview) {
            Box(Modifier.matchParentSize().clip(shape).background(Color.Black.copy(alpha = .55f))
                .testTag("track-preview-${sleeve.id}"), contentAlignment = Alignment.Center) {
                Symbol(if (playing && s.ownsQueue(source)) Glyph.Pause else Glyph.Play, Modifier.size(23.dp), Color.White)
            }
        } else if (signal && current) TrackSignal(playing, s.reduced)
    }
}

internal fun groupedRowShape(first: Boolean, last: Boolean, radius: Dp = 16.dp): RoundedCornerShape {
    val top = if (first) radius else 4.dp
    val bottom = if (last) radius else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
internal fun DetailTrack(s: PlayerState, song: TrackSummary, index: Int, tracks: List<TrackSummary>,
    source: String, compact: Boolean, modifier: Modifier, release: CatalogEntry? = null) {
    val cs = MaterialTheme.colorScheme
    val current = s.isCurrentRow(index, tracks, source)
    val album = release != null
    val sleeve = Sleeve(song.id, song.coverUrl ?: release?.coverUrl)
    val subtitle = when {
        release == null -> song.album.trim().takeUnless { it.equals(song.name.trim(), ignoreCase = true) }
        song.artists != release.artists -> song.artist
        else -> null
    }
    val shape = if (album) groupedRowShape(index == 0, index == tracks.lastIndex, 20.dp) else RoundedCornerShape(14.dp)
    val gap = if (compact) 8.dp else if (album) 14.dp else 10.dp
    SongActions(s, song, modifier) { menu ->
        Row(Modifier.fillMaxWidth().clip(shape)
            .background(if (current) currentSongColor() else if (album) cs.surfaceContainer else Color.Transparent)
            .artCombinedClickable(sleeve, menu) { s.selectSong(index, tracks, source) }
            .semantics { selected = current }
            .then(if (album) Modifier.testTag("album-track-${song.id}") else Modifier)
            .heightIn(min = if (album) 56.dp else 72.dp)
            .padding(start = if (compact) 10.dp else gap, end = if (compact) 4.dp else gap, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                val rank = Modifier.widthIn(min = if (album) 24.dp else 20.dp)
                if (current && (!album || s.playing)) Box(rank, contentAlignment = Alignment.Center) {
                    if (album) Symbol(Glyph.Stats, Modifier.size(18.dp), playbackScheme.primary)
                    else TrackSignal(s.playing, s.reduced)
                } else Text((index + 1).toString(), rank, style = MaterialTheme.typography.labelLarge,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = if (current) playbackScheme.primary else cs.onSurfaceVariant)
            }
            SongCover(s, sleeve, Modifier.size(if (album) 42.dp else if (compact) 44.dp else 52.dp), source, signal = compact, current = current)
            Column(Modifier.weight(1f)) {
                TrackTitle(song.name, current, maxLines = if (compact) 2 else 1)
                if (!subtitle.isNullOrBlank()) HoverLabel(subtitle, MaterialTheme.typography.bodySmall, muted = true)
            }
            if (!compact) TimeLabel(song.seconds)
            TrackActions(s, song, menu)
        }
    }
}

@Composable
internal fun CompactTrackRow(s: PlayerState, songs: List<TrackSummary>, index: Int, source: String,
    modifier: Modifier = Modifier, plays: Long? = null, duration: Boolean = false, titleLines: Int = 2) {
    val song = songs[index]
    val current = s.isCurrentRow(index, songs, source)
    val pause = current && s.ownsQueue(source) && s.transportPlaying
    SongActions(s, song) { menu ->
        Row(modifier.fillMaxWidth().background(if (current) currentSongColor() else Color.Transparent)
            .artCombinedClickable(song.sleeve, menu, onClickLabel = if (pause) "暂停" else "播放") {
                s.selectSong(index, songs, source)
            }.heightIn(min = 56.dp).padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (plays != null) {
                val style = MaterialTheme.typography.labelLarge
                val digits = songs.size.toString().length.coerceAtLeast(2)
                val width = with(LocalDensity.current) { style.fontSize.toDp() * (.68f * digits) }
                Label((index + 1).toString(), style.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontFeatureSettings = "tnum"), muted = true, modifier = Modifier.width(width))
            }
            SongCover(s, song.sleeve, Modifier.size(40.dp), source, current = current)
            Column(Modifier.weight(1f)) {
                TrackTitle(song.name, current, maxLines = titleLines)
                val subtitle = MaterialTheme.typography.bodySmall
                if (plays != null && plays > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HoverLabel(song.artist, subtitle, muted = true, modifier = Modifier.weight(1f, fill = false))
                        Label("$plays 次", subtitle, muted = true)
                    }
                } else HoverLabel(song.artist, subtitle, muted = true)
            }
            if (duration) TimeLabel(song.seconds)
            TrackActions(s, song, menu)
        }
    }
}

@Composable
internal fun TrackRow(
    index: Int,
    s: PlayerState,
    t: IeyDensityTokens,
    sequence: List<TrackSummary>,
    source: String?,
    first: Boolean = index == 0,
    last: Boolean = index == sequence.lastIndex,
    wideColumns: Boolean = false,
    segmented: Boolean = t.size != SizeClass.Compact,
    onChoose: (() -> Unit)? = null,
    titleColumnWeight: Float = .65f,
    ordinal: Int? = null,
    recommendationReason: String? = null,
    headline: (@Composable () -> Unit)? = null,
) {
    val song = sequence[index]
    val colors = MaterialTheme.colorScheme
    val current by remember(s, index, sequence, source) {
        derivedStateOf(structuralEqualityPolicy()) { s.isCurrentRow(index, sequence, source) }
    }
    val shape = groupedRowShape(first, last)
    val sleeve = song.sleeve
    val accent by remember(s, sleeve) { derivedStateOf(structuralEqualityPolicy()) { s.artworkPalette(sleeve).c0 } }
    val interactions = remember { MutableInteractionSource() }
    val itemInteractions = rememberWithoutHoverIndication(interactions)
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val fontScale = LocalDensity.current.fontScale
    val compact = t.size == SizeClass.Compact
    val stackedTime = !compact && !wideColumns && fontScale > 1.25f
    val wrapTitle = t.size == SizeClass.Compact || stackedTime
    val base = if (current) currentSongColor() else colors.surfaceContainer
    SongActions(s, song) { openMenu ->
        val light = rowProgress(openMenu.expanded, MaterialTheme.motionScheme.fastEffectsSpec())
        CompositionLocalProvider(LocalRippleConfiguration provides RippleConfiguration(color = interactionColor(s, sleeve))) {
            SegmentedListItem(
                onClick = {
                    onChoose?.invoke()
                    s.selectSong(index, sequence, source)
                },
                onLongClick = openMenu,
                onLongClickLabel = "歌曲操作",
                shapes = ListItemDefaults.shapes(shape = shape, hoveredShape = shape),
                modifier =
                    Modifier.fillMaxWidth()
                        .then(if (fontScale > 1.05f || wrapTitle || recommendationReason != null) Modifier.heightIn(min = t.row) else Modifier.height(t.row))
                        .testTag("track-row-${song.id}").semantics { selected = current }
                        .clip(shape)
                        .drawBehind {
                            drawRect(if (light == null) base else lerp(base, accent, light.value * if (current) .15f else .26f))
                        }.artHover(sleeve),
                interactionSource = itemInteractions,
                verticalAlignment = Alignment.CenterVertically,
                colors = ListItemDefaults.segmentedColors(containerColor = Color.Transparent),
                contentPadding = PaddingValues(horizontal = if (compact && fontScale > 1.2f) 4.dp else if (segmented || ordinal != null) 10.dp else 4.dp,
                    vertical = if (fontScale > 1.05f) 6.dp else 0.dp),
                leadingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!compact && ordinal != null) Label(ordinal.toString(), MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = if (current) playbackScheme.primary else colors.onSurfaceVariant, modifier = Modifier.widthIn(min = 23.dp))
                        SongCover(s, sleeve, Modifier.size(40.dp), source,
                            preview = (hovered || focused) && !openMenu.expanded, signal = true, current = current)
                    }
                },
                supportingContent =
                    if (wideColumns && recommendationReason == null) null
                    else {
                        {
                            Column {
                                if (stackedTime) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    HoverLabel(song.artist, MaterialTheme.typography.bodySmall, muted = true, maxLines = 2)
                                    TimeLabel(song.seconds)
                                } else if (!wideColumns) HoverLabel(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                                if (recommendationReason != null) Label(recommendationReason, MaterialTheme.typography.labelMedium,
                                    color = colors.tertiary, maxLines = 2)
                            }
                        }
                    },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrackTimeGap)) {
                        if (!compact && !stackedTime) TimeLabel(song.seconds, Modifier.widthIn(min = if (wideColumns) 56.dp else 38.dp))
                        TrackActions(s, song, openMenu)
                    }
                },
            ) {
                if (headline != null) headline()
                else if (wideColumns) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrackTitle(song.name, current, Modifier.weight(titleColumnWeight))
                        HoverLabel(
                            song.artist,
                            MaterialTheme.typography.bodySmall,
                            muted = true,
                            modifier = Modifier.weight(1f - titleColumnWeight),
                        )
                    }
                } else TrackTitle(song.name, current, maxLines = when {
                    wrapTitle && fontScale >= 1.65f -> 4
                    wrapTitle -> 2
                    else -> 1
                })
            }
        }
    }
}

@Composable
internal fun TrackSignal(playing: Boolean, reduced: Boolean) {
    val phase by rememberMotionPhase(playing && !reduced)
    val playback = playbackScheme
    val color = playback.onPrimary
    Canvas(
        Modifier.size(18.dp)
            .background(playback.primary, CircleShape)
            .padding(3.dp)
            .semantics { contentDescription = if (playing) "正在播放" else "已暂停" }
    ) {
        repeat(4) { index ->
            val half =
                size.height *
                    if (playing) .25f + .15f * kotlin.math.sin(phase * 4f + index * 1.8f) else .07f
            val x = size.width * (.14f + index * .24f)
            drawLine(
                color,
                Offset(x, center.y - half),
                Offset(x, center.y + half),
                2.dp.toPx(),
                StrokeCap.Round,
            )
        }
    }
}

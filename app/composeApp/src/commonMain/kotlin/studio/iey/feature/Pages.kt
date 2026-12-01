@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.graphics.shapes.Morph
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun SharedTransitionScope.Pages(
    route: String,
    s: PlayerState,
    t: IeyDensityTokens,
    dockInset: Dp,
) {
    val compact = t.size == SizeClass.Compact
    val home = route == Tab.Home.name
    val saved = SavedMedia.entries.firstOrNull { it.route == route }
    if (saved != null) {
        SavedMediaPage(s, saved, t, dockInset)
        return
    }
    if (route == "liked" || route == "recent") {
        CollectionPage(s, t, liked = route == "liked", inset = dockInset)
        return
    }
    if (route == Tab.Search.name) {
        SearchPage(s, t, dockInset)
        return
    }
    if (route == "userplaylists") {
        SavedPlaylistsPage(s, t, dockInset)
        return
    }
    if (route.startsWith("artist/")) {
        ArtistDetailPage(s, t, route.substringAfter('/').toULong(), dockInset)
        return
    }
    if (route.startsWith("list/")) {
        PlaylistDetailPage(s, t, route.substringAfter('/').toULong(), dockInset)
        return
    }
    if (route.startsWith("album/")) {
        AlbumPage(s, t, route.substringAfter('/').toULong(), dockInset)
        return
    }
    Column(
        Modifier.widthIn(max = t.maxContent)
            .fillMaxWidth()
            .then(when (route) {
                Tab.Home.name -> Modifier.testTag("home-scroll")
                Tab.Library.name -> Modifier.testTag("library-scroll")
                else -> Modifier
            })
            .verticalScroll(rememberScrollState())
            .padding(horizontal = t.gutter)
            .padding(
                top = if (compact) 12.dp else if (home) 24.dp else 16.dp,
                bottom = t.gutter + dockInset,
            ),
        verticalArrangement =
            Arrangement.spacedBy(
                if (home && !compact) 30.dp else if (compact && !home) 12.dp else 16.dp
            ),
    ) {
        if (compact && route in listOf(Tab.Home.name, Tab.Discover.name, Tab.Library.name))
            SearchHeader(s, compact, sharedArt("search-surface"))
        if (route in listOf(Tab.Discover.name, "new"))
            LaunchedEffect(s.repository, s.retry) { s.loadNewSongs() }
        when {
            route == "daily" -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
                    Label(s.recommendationTitle, MaterialTheme.typography.headlineLarge)
                }
                if (s.daily.isEmpty()) StatusLine(s.songsStatus) { s.retry++ }
                else GroupedTracks(s.daily, s, t, "daily")
            }
            route == Tab.Home.name -> HomePage(s, t)
            route == Tab.Discover.name -> DiscoverPage(s, t)
            route == "stats" -> StatsPage(s)
            route == "new" -> {
                PageTitle("推荐新歌", s)
                if (s.newSongs.isEmpty())
                    StatusLine(s.feedStatus[Feed.NewSongs] ?: "暂无新歌") { s.retry++ }
                else GroupedTracks(s.newSongs, s, t, "new")
            }
            route == "playlists" -> {
                PageTitle("推荐歌单", s)
                SleeveGallery(s.playlists, s)
            }
            route == Tab.Library.name -> LibraryPage(s, t)
            route == Tab.Profile.name -> ProfilePage(s)
            route.startsWith("settings/") -> ProfilePage(s, SettingsPane.entries.firstOrNull { it.route == route })
        }
    }
}

internal data class LibraryLink(val title: String, val icon: Glyph, val route: String)

internal val libraryLinks =
    listOf(
        LibraryLink("我喜欢的音乐", Glyph.Heart, "liked"),
        LibraryLink("最近播放", Glyph.History, "recent"),
        LibraryLink("听歌统计", Glyph.Stats, "stats"),
    )

@Composable
internal fun SearchHeader(s: PlayerState, compact: Boolean, pillModifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.weight(1f)) {
            if (!compact && s.stack.lastOrNull() == Tab.Search.name) {
                SearchInput(s, Modifier.widthIn(max = 480.dp).fillMaxWidth().height(44.dp).testTag("search-pill"))
            } else {
                Surface(
                    onClick = s::openSearch,
                    modifier =
                        pillModifier.widthIn(max = if (compact) Dp.Unspecified else 480.dp)
                            .fillMaxWidth()
                            .height(if (compact) 48.dp else 44.dp)
                            .testTag("search-pill"),
                    shape = CircleShape,
                    color = cs.surfaceContainerHigh.copy(alpha = .87f),
                ) {
                    Row(
                        Modifier.padding(horizontal = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Symbol(Glyph.Search, Modifier.size(17.dp), cs.onSurfaceVariant)
                        Label("搜索歌曲或歌手", MaterialTheme.typography.bodyMedium, muted = true)
                    }
                }
            }
        }
        if (!compact) {
            Action(Glyph.Stats, "听歌统计", { s.open("stats") }, tone = ActionTone.Ghost, size = 40.dp)
            val inSettings = s.stack.lastOrNull().let { it == Tab.Profile.name || it?.startsWith("settings/") == true }
            IconButton(
                onClick = { s.open(Tab.Profile.name) },
                modifier = Modifier.size(40.dp).semantics {
                    selected = inSettings
                    contentDescription = "设置"
                },
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = if (inSettings) cs.primaryContainer else Color.Transparent,
                    contentColor = if (inSettings) cs.onPrimaryContainer else cs.onSurface,
                ),
            ) { Symbol(Glyph.Settings, Modifier.size(20.dp)) }
            val account = s.account
            Surface(
                onClick = { if (s.nickname == null) s.requestLogin() else s.open(Tab.Profile.name) },
                shape = CircleShape,
                color = cs.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.height(36.dp).padding(start = 5.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    AccountAvatar(account?.avatarUrl, Modifier.size(27.dp), 16.dp)
                    Label(
                        s.nickname ?: "登录",
                        MaterialTheme.typography.labelLarge,
                        modifier = Modifier.widthIn(max = 80.dp),
                    )
                }
            }
        }
        Action(
            if (s.dark) Glyph.Sun else Glyph.Moon,
            "切换日夜模式",
            { s.dark = !s.dark },
            tone = ActionTone.Ghost,
            size = 40.dp,
        )
    }
}

@Composable
private fun PageTitle(title: String, s: PlayerState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
        Label(title, MaterialTheme.typography.headlineLarge)
    }
}

@Composable
private fun StatsPage(s: PlayerState) {
    PageTitle("听歌统计", s)
    val stats = s.stats
    ListeningWeek(stats, s.date.dayOfWeek.ordinal, s.reduced)
    if (stats.ranking.isNotEmpty()) {
        Label("本周播放次数排行", MaterialTheme.typography.titleLarge)
        val tracks = remember(stats.ranking) { stats.ranking.map { it.track } }
        var visible by rememberSaveable { mutableIntStateOf(10) }
        TonalGroup {
            stats.ranking.take(visible).forEachIndexed { index, entry ->
                SongActions(s, entry.track) { menu ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(role = Role.Button, onLongClick = menu, onLongClickLabel = "歌曲操作") { s.play(entry.track, tracks) }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Label(
                            (index + 1).toString().padStart(2, '0'),
                            MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(30.dp),
                        )
                        Artwork(entry.track.sleeve, Modifier.size(40.dp), radius = 8.dp)
                        Column(Modifier.weight(1f)) {
                            TrackTitle(entry.track.name, s.playing && s.track?.id == entry.track.id)
                            Label(
                                entry.track.artist,
                                MaterialTheme.typography.bodySmall,
                                muted = true,
                            )
                        }
                        Label("${entry.plays} 次", MaterialTheme.typography.bodySmall, muted = true)
                        SongActionButton(entry.track, menu)
                    }
                }
            }
        }
        if (visible < tracks.size) TextButton(onClick = { visible += 20 }) { Text("查看更多排名") }
    }
    s.feedStatus[Feed.Stats]?.let { StatusLine(it) { s.retry++ } }
}

@Composable
internal fun Facets(labels: List<String>, selected: Int, onClick: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Column(
                Modifier.selectable(active, role = Role.Tab) { onClick(index) }
                    .padding(horizontal = 4.dp)
                    .heightIn(min = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Label(
                    label,
                    if (active) MaterialTheme.typography.labelLarge
                    else MaterialTheme.typography.bodyMedium,
                    color = if (active) colors.onSurface else colors.onSurfaceVariant,
                )
                Spacer(
                    Modifier.padding(top = 5.dp)
                        .size(16.dp, 2.dp)
                        .background(if (active) colors.primary else Color.Transparent)
                )
            }
        }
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
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Label(name, style)
        Symbol(
            Glyph.Down,
            Modifier.size(14.dp).rotate(-90f),
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SharedTransitionScope.sharedArt(key: String): Modifier {
    val motion = MaterialTheme.motionScheme
    return Modifier.sharedBounds(
        rememberSharedContentState(key),
        LocalNavAnimatedContentScope.current,
        boundsTransform = { _, _ -> motion.defaultSpatialSpec() },
        enter = androidx.compose.animation.fadeIn(motion.defaultEffectsSpec()),
        exit = androidx.compose.animation.fadeOut(motion.defaultEffectsSpec()),
    )
}

@Composable
fun GroupedTracks(
    songs: List<TrackSummary>,
    s: PlayerState,
    t: IeyDensityTokens,
    source: String? = null,
    onChoose: (() -> Unit)? = null,
) {
    TonalGroup(segmented = t.size != SizeClass.Compact) { TrackRows(songs, s, t, source = source, onChoose = onChoose) }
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
            key(song.id) {
                TrackRow(song, s, t, sequence, source, index == 0, index == songs.lastIndex, wideColumns, segmented, onChoose)
            }
        }
    }
}

@Composable
internal fun TrackRow(
    song: TrackSummary,
    s: PlayerState,
    t: IeyDensityTokens,
    sequence: List<TrackSummary>,
    source: String?,
    first: Boolean,
    last: Boolean,
    wideColumns: Boolean = false,
    segmented: Boolean = t.size != SizeClass.Compact,
    onChoose: (() -> Unit)? = null,
    titleColumnWeight: Float = .65f,
    ordinal: Int? = null,
    headline: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val current = s.track?.id == song.id
    val playing = current && s.playing
    val top = if (first) 16.dp else 4.dp
    val bottom = if (last) 16.dp else 4.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    val sleeve = song.sleeve
    val accent = (s.trackPalette(sleeve) ?: sleeve.palette).c0
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val sameSelection = current && source == s.queueSource
    val fontScale = LocalDensity.current.fontScale
    val stackedTime = !wideColumns && fontScale > 1.25f
    val base = if (current) colors.secondaryContainer else colors.surfaceContainer
    val morph = remember { Morph(MaterialShapes.Square, MaterialShapes.Cookie7Sided) }
    val progress =
        animateFloatAsState(
            if (current) 1f else 0f,
            MaterialTheme.motionScheme.fastSpatialSpec(),
        )
    val thumbnail = remember {
        GenericShape { size, _ ->
            val path = morph.toPath(progress.value.coerceIn(0f, 1f))
            path.transform(Matrix().apply { scale(size.width, size.height) })
            addPath(path)
        }
    }
    SongActions(s, song) { openMenu ->
        val light = animateFloatAsState(if (hovered || openMenu.expanded) 1f else 0f,
            MaterialTheme.motionScheme.fastEffectsSpec())
        SegmentedListItem(
            onClick = {
                onChoose?.invoke()
                if (sameSelection) s.togglePlayback() else s.play(song, sequence, source)
            },
            onLongClick = openMenu,
            onLongClickLabel = "歌曲操作",
            shapes = ListItemDefaults.shapes(shape = shape),
            modifier =
                Modifier.fillMaxWidth()
                    .then(if (fontScale > 1.05f) Modifier.heightIn(min = t.row) else Modifier.height(t.row))
                    .testTag("track-row-${song.id}")
                    .clip(shape)
                    .drawBehind { drawRect(lerp(base, accent, light.value * if (current) .15f else .26f)) },
            interactionSource = interactions,
            verticalAlignment = Alignment.CenterVertically,
            colors = ListItemDefaults.segmentedColors(containerColor = Color.Transparent),
            contentPadding = PaddingValues(horizontal = if (segmented || ordinal != null) 10.dp else 4.dp,
                vertical = if (fontScale > 1.05f) 6.dp else 0.dp),
            leadingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ordinal != null) Label(ordinal.toString(), MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (current) colors.primary else colors.onSurfaceVariant, modifier = Modifier.widthIn(min = 23.dp))
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Artwork(
                            sleeve,
                            Modifier.size(40.dp),
                            shape = thumbnail,
                            onPalette = { s.cacheTrackPalette(sleeve, it) },
                        )
                        if ((hovered || focused) && !openMenu.expanded) {
                            Box(Modifier.matchParentSize().clip(thumbnail).background(Color.Black.copy(alpha = .55f))
                                .testTag("track-preview-${song.id}"), contentAlignment = Alignment.Center) {
                                Symbol(if (sameSelection && playing) Glyph.Pause else Glyph.Play, Modifier.size(23.dp), Color.White)
                            }
                        } else if (current) TrackSignal(playing, s.reduced)
                    }
                }
            },
            supportingContent =
                if (wideColumns) null
                else {
                    {
                        if (stackedTime) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Label(song.artist, MaterialTheme.typography.bodySmall, muted = true, maxLines = 2)
                            TimeLabel(song.seconds)
                        } else Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                    }
                },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!stackedTime) TimeLabel(song.seconds, Modifier.widthIn(min = if (wideColumns) 56.dp else 38.dp))
                    SongActionButton(song, openMenu)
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
                    TrackTitle(song.name, playing, Modifier.weight(titleColumnWeight))
                    Label(
                        song.artist,
                        MaterialTheme.typography.bodySmall,
                        muted = true,
                        modifier = Modifier.weight(1f - titleColumnWeight),
                    )
                }
            } else TrackTitle(song.name, playing, maxLines = if (stackedTime) 2 else 1)
        }
    }
}

@Composable
private fun TrackSignal(playing: Boolean, reduced: Boolean) {
    val phase by rememberMotionPhase(playing && !reduced)
    val color = MaterialTheme.colorScheme.onPrimary
    Canvas(
        Modifier.size(18.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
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

@Composable
internal fun ConnectedButtonGroup(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        labels.forEachIndexed { index, label ->
            ToggleButton(
                checked = index == selected,
                onCheckedChange = { select(index) },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp),
                shapes =
                    when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
            ) {
                Text(label)
            }
        }
    }
}

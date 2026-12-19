@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.material3.carousel.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

internal val LocalHomeInbox = staticCompositionLocalOf { false }

internal val IeyDensityTokens.homeTopPadding: Dp
    get() = if (size == SizeClass.Compact || viewportHeight < 308.dp) 12.dp else 24.dp

@Composable
internal fun androidx.compose.animation.SharedTransitionScope.HomePage(s: PlayerState, t: IeyDensityTokens, scroll: ScrollState) {
    val compact = t.size == SizeClass.Compact
    val atTop = remember(scroll) { scroll.value == 0 }
    val sections = rememberShelfStage(LocalShortTabMotion.current && atTop && !s.reduced)
    val unavailable = compact && s.recommendationsUnavailable
    if (unavailable) {
        TonalGroup(contentPadding = PaddingValues(20.dp)) {
            val retrying = s.retryingRecommendations
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Label(if (retrying) "正在加载推荐" else "暂时无法加载推荐", MaterialTheme.typography.titleLarge)
                if (retrying) BusyIndicator(Modifier.size(18.dp))
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !retrying, onClick = {
                    s.dailyRetry++
                    s.playlistsRetry++
                }) { Text("重试") }
                if (s.deviceMusic != null) FilledTonalButton(onClick = { s.open("device") }) { Text("本地音乐") }
                else FilledTonalButton(onClick = { s.selectTab(Tab.Profile) }) { Text("打开我的音乐") }
                if (s.nickname != null) TextButton(onClick = { s.open("daily") }) { Text("往期推荐") }
            }
        }
    } else DailyCarousel(s, t)
    val pinned = s.pinnedPlaylists
    if (pinned.isNotEmpty()) {
        SectionTitle("已固定") { s.open("userplaylists") }
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pinned, key = { it.id.toString() }) { list ->
                Surface(onClick = { s.openPlaylist(list) }, shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.width(192.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Artwork(list.sleeve, Modifier.size(44.dp), radius = 8.dp)
                        HoverLabel(list.name, MaterialTheme.typography.titleSmall, maxLines = 2)
                    }
                }
            }
        }
    }
    LaunchedEffect(s, s.nickname, s.accountGeneration, s.dailyRetry) { s.prepareFm() }
    if (compact && sections > 0) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 300.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FmHeading(Modifier.weight(.58f), compact = true)
                        Box(Modifier.weight(.42f).heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
                            Label("我喜欢的音乐", MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        }
                    }
                    val tileHeight = maxOf(64.dp, with(LocalDensity.current) { 36.sp.toDp() } + 20.dp)
                    Row(Modifier.fillMaxWidth().height(tileHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioTile(s, Modifier.weight(.58f).fillMaxHeight(), compact = true)
                        LikedTile(s, Modifier.weight(.42f).fillMaxHeight())
                    }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FmHeading()
                RadioTile(s)
                LikedTile(s, Modifier.fillMaxWidth(), horizontal = true)
            }
        }
        val guest = s.isGuest
        val showRecent = s.recent.isNotEmpty() || s.feedStatus[Feed.Recent] != null
        if (sections < 2) return
        if (!guest && showRecent) RecentPanel(s, t)
        if (!unavailable) RecommendedPlaylists(s, "home-playlists", "home-playlist")
        if (guest && showRecent) RecentPanel(s, t)
    } else if (sections > 0)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 650.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) && s.recent.size >= 3) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Column(Modifier.weight(.43f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopFmHeading(s)
                        RadioTile(s, Modifier.weight(1f))
                    }
                    Box(Modifier.weight(.57f)) { RecentPanel(s, t) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(30.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { DesktopFmHeading(s); RadioTile(s) }
                    RecentPanel(s, t)
                }
            }
        }
    if (!compact && sections == 2) PlaylistPreview(s, t)
}

@Composable
private fun DesktopFmHeading(s: PlayerState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FmHeading(Modifier.weight(1f))
        TextButton(onClick = { if (s.isGuest) s.requestLogin() else s.open("liked") }) {
            Symbol(Glyph.Heart, Modifier.size(18.dp), filled = true)
            Spacer(Modifier.width(6.dp))
            Text("我喜欢的音乐")
        }
    }
}

@Composable
internal fun SectionPlay(
    s: PlayerState,
    songs: List<TrackSummary>,
    source: String,
    name: String,
    size: Dp = 38.dp,
    modifier: Modifier = Modifier,
    tonal: Boolean = false,
) {
    val current = s.hasQueueFor(source)
    val playing = current && s.transportPlaying
    val colors = MaterialTheme.colorScheme
    val morph by
        animateFloatAsState(if (playing) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    Transport(
        playing,
        morph,
        { 0f },
        size,
        description = (if (playing) "暂停" else "播放") + name,
        fill = if (tonal) colors.surfaceContainerHigh else colors.primary,
        ink = if (tonal) colors.onSurfaceVariant else colors.onPrimary,
        modifier = modifier,
        enabled = current || songs.isNotEmpty(),
    ) {
        s.playOrToggle(songs, source)
    }
}

@Composable
private fun DailyCarousel(s: PlayerState, t: IeyDensityTokens) {
    val compact = t.size == SizeClass.Compact
    val songs = s.daily
    val navigation = rememberShelfNavigation(songs.size, s.reduced)
    val guest = s.isGuest
    val heading = if (guest) s.recommendationTitle else "今日推荐"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        val narrow = width < 520.dp
        val largeText = compact && width < 300.dp * LocalDensity.current.fontScale
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SectionTitle(
                    heading,
                    MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    Modifier.weight(1f).wrapContentWidth(Alignment.Start),
                ) { s.open("daily") }
                if (guest && !compact) LoginButton(s, "登录看每日推荐")
                SectionPlay(s, songs, "daily", heading, 48.dp, Modifier.testTag("daily-play"))
                if (LocalHomeInbox.current && s.repository is CompanionRepository) InboxButton(s)
            }
            // Leave room for the section heading and a gap above the dock in landscape.
            val height = when {
                largeText -> 228.dp
                compact -> 168.dp
                else -> (t.viewportHeight - t.homeTopPadding - 68.dp).coerceIn(112.dp, 216.dp)
            }
            val short = height < 160.dp
            val leadWidth =
                if (largeText) width else if (compact) minOf(220.dp, width * .62f) else width * if (narrow) .82f else .38f
            if (songs.isEmpty()) {
                StatusLine(s.songsStatus, loading = { LoadingCarousel(it, leadWidth, height) }) { s.dailyRetry++ }
                return@Column
            }
            val peek = if (largeText) 40.dp else minOf(leadWidth * .66f, width - leadWidth - 8.dp)
            HorizontalMultiBrowseCarousel(
                state = navigation.state,
                preferredItemWidth = leadWidth,
                modifier = Modifier.fillMaxWidth().height(height),
                itemSpacing = 8.dp,
                minSmallItemWidth = if (compact) peek else if (narrow) 40.dp else 114.dp,
                maxSmallItemWidth = if (compact) peek else if (narrow) 62.dp else 138.dp,
            ) { index ->
                val track = songs[index]
                val sleeve = track.sleeve
                val info = carouselItemDrawInfo
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val fullWidth = maxWidth
                    SongActions(s, track, Modifier.fillMaxSize()) { menu ->
                        Box(
                            navigation.item(index).fillMaxSize()
                                .visibleCarouselItem { info.maskRect }.clip(RoundedCornerShape(19.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .testTag("daily-card-$index")
                                .artCombinedClickable(sleeve, menu) { s.selectSong(index, songs, "daily") }
                        ) {
                            Artwork(
                                sleeve,
                                Modifier.align(Alignment.Center)
                                    .wrapContentSize(unbounded = true)
                                    .requiredSize(fullWidth, height)
                                    .testTag("hero-cover-$index"),
                                radius = 0.dp,
                                captionPalette = s.artworkPalette(sleeve),
                                onPalette = { s.cacheTrackPalette(sleeve, it) },
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = s.isCurrentRow(index, songs, "daily"),
                                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                                enter = androidx.compose.animation.scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
                                exit = androidx.compose.animation.scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
                            ) {
                                val colors = MaterialTheme.colorScheme
                                Box(Modifier.size(30.dp).background(colors.tertiary, MaterialShapes.Cookie7Sided.toShape()),
                                    contentAlignment = Alignment.Center) {
                                    val pauses = s.transportPlaying && s.hasQueueFor("daily")
                                    Symbol(if (pauses) Glyph.Pause else Glyph.Play, Modifier.size(16.dp), colors.onTertiary)
                                }
                            }
                            // Anchor the full caption to the visible start and crop it with the card.
                            Column(Modifier.align(Alignment.BottomStart)
                                .wrapContentWidth(Alignment.Start, unbounded = true).width(fullWidth)
                                .graphicsLayer {
                                    alpha = ((info.maskRect.width - 64.dp.toPx()) / 44.dp.toPx()).coerceIn(0f, 1f)
                                }
                                .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = 12.dp)) {
                                HoverLabel(track.name, MaterialTheme.typography.headlineLarge.copy(
                                    fontSize = if (largeText) 22.sp else if (compact || short) 24.sp else 32.sp,
                                    lineHeight = if (largeText) 26.sp else if (compact || short) 28.sp else 36.sp,
                                    fontWeight = FontWeight.Black), color = Color.White, maxLines = if (short) 1 else 2)
                                HoverLabel(track.artist, MaterialTheme.typography.labelMedium, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LikedTile(s: PlayerState, modifier: Modifier, horizontal: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val guest = s.isGuest
    val background = cs.surfaceContainerHigh
    val ink = cs.onSurface
    val subtitle = if (guest) "登录同步" else "${s.likedCount} 首"
    Box(
        modifier
            .testTag("liked-tile")
            .clip(RoundedCornerShape(18.dp))
            .background(background)
            .clickable(role = Role.Button) { if (guest) s.requestLogin() else s.open("liked") }
    ) {
        // Keep both lobes round even when the compact tile constrains its height.
        Canvas(Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 9.dp)
            .requiredSize(78.dp, 66.dp).rotate(-14f)) {
            val w = size.width
            val h = size.height
            val heart = Path().apply {
                moveTo(w * .5f, h * .17f)
                cubicTo(w * .27f, -h * .19f, -w * .08f, h * .08f, w * .025f, h * .42f)
                cubicTo(w * .08f, h * .63f, w * .34f, h * .87f, w * .46f, h * .96f)
                quadraticTo(w * .5f, h, w * .54f, h * .96f)
                cubicTo(w * .66f, h * .87f, w * .92f, h * .63f, w * .975f, h * .42f)
                cubicTo(w * 1.08f, h * .08f, w * .73f, -h * .19f, w * .5f, h * .17f)
                close()
            }
            drawPath(heart, cs.secondary.copy(alpha = .21f))
        }
        if (horizontal) Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("我喜欢的音乐", MaterialTheme.typography.titleMedium, color = ink,
                modifier = Modifier.weight(1f), maxLines = 2)
            Label(subtitle, MaterialTheme.typography.bodySmall, color = ink)
        } else Row(Modifier.fillMaxSize().padding(horizontal = 12.dp).semantics { contentDescription = "我喜欢的音乐" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Symbol(Glyph.Heart, Modifier.size(20.dp), ink)
            Label(subtitle, MaterialTheme.typography.titleSmall, color = ink)
        }
    }
}

@Composable
internal fun RecentPanel(s: PlayerState, t: IeyDensityTokens) {
    // The full-screen player obscures this shelf. Keep its four rows stable
    // while history changes and read the latest order as soon as it is visible.
    val songs = if (studio.iey.theme.LocalVisualActivity.current) s.recent else
        remember(s) { androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { s.recent } }
    Column(
        Modifier.fillMaxWidth().testTag("recent-panel"),
        verticalArrangement =
            Arrangement.spacedBy(if (t.size == SizeClass.Compact) 8.dp else 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("最近播放", MaterialTheme.typography.titleMedium,
                Modifier.weight(1f).wrapContentWidth(Alignment.Start).testTag("recent-heading")) { s.open("recent") }
            if (songs.isNotEmpty()) SectionPlay(s, songs, "recent", "最近播放", tonal = true)
        }
        if (songs.isEmpty()) StatusLine(s.feedStatus[Feed.Recent] ?: "暂无最近播放", loading = { LoadingTracks(it, 4) }) { s.retryFeed(Feed.Recent) }
        else
            TrackRows(
                songs.take(4),
                s,
                if (t.size == SizeClass.Compact) t.copy(row = 56.dp) else t,
                songs,
                source = "recent",
                segmented = true,
            )
    }
}

// Match pointer, semantics and indication bounds to the slice drawn by the carousel.
internal fun Modifier.visibleCarouselItem(mask: () -> androidx.compose.ui.geometry.Rect): Modifier =
    layout { measurable, constraints ->
        val rect = mask()
        val width = rect.width.roundToInt().coerceIn(1, constraints.maxWidth)
        val body = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(constraints.maxWidth, body.height) { body.place(rect.left.roundToInt(), 0) }
    }

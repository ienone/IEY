@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.material3.carousel.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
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

@Composable
internal fun HomePage(s: PlayerState, t: IeyDensityTokens) {
    val compact = t.size == SizeClass.Compact
    DailyCarousel(s, compact)
    LaunchedEffect(s, s.nickname, s.retry) { s.prepareFm() }
    if (compact) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 300.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioTile(s, Modifier.weight(.58f).fillMaxHeight(), compact = true)
                    LikedTile(s, Modifier.weight(.42f).fillMaxHeight())
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RadioTile(s)
                LikedTile(s, Modifier.fillMaxWidth(), horizontal = true)
            }
        }
        val guest = s.nickname == null && s.repository is QrLoginRepository
        val showRecent = s.recent.isNotEmpty() || s.feedStatus[Feed.Recent] == "加载失败"
        if (!guest && showRecent) RecentPanel(s, t)
        CompactPlaylistShelf(s)
        if (guest && showRecent) RecentPanel(s, t)
    } else
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 650.dp) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    RadioTile(s, Modifier.weight(.43f).fillMaxHeight())
                    Box(Modifier.weight(.57f)) { RecentPanel(s, t) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(30.dp)) {
                    RadioTile(s)
                    RecentPanel(s, t)
                }
            }
        }
    if (!compact) PlaylistPreview(s, t)
}

@Composable
internal fun SectionPlay(
    s: PlayerState,
    songs: List<TrackSummary>,
    source: String,
    name: String,
    size: Dp = 38.dp,
    modifier: Modifier = Modifier,
    emptyAction: (() -> Unit)? = null,
) {
    val current = s.queueSource == source && s.track != null
    val playing = current && s.playing
    val morph by
        animateFloatAsState(if (playing) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    Transport(
        playing,
        morph,
        { 0f },
        size,
        description = (if (playing) "暂停" else "播放") + name,
        modifier = modifier,
        enabled = songs.isNotEmpty() || emptyAction != null,
    ) {
        if (current) s.togglePlayback()
        else if (songs.isNotEmpty()) s.play(songs.first(), songs.toList(), source)
        else emptyAction?.invoke()
    }
}

@Composable
private fun DailyCarousel(s: PlayerState, compact: Boolean) {
    val songs = s.daily
    val date = s.date
    val guest = s.nickname == null && s.repository is QrLoginRepository
    val heading = if (guest) s.recommendationTitle else "今日推荐"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        val narrow = width < 520.dp
        val largeText = compact && width < 300.dp * LocalDensity.current.fontScale
        val dateOrLogin: @Composable () -> Unit = {
            if (guest) {
                TextButton(onClick = s::requestLogin) { Text("登录看每日推荐") }
            } else {
                val day = "${date.month.ordinal + 1}月${date.day}日"
                val weekday = "星期${"一二三四五六日"[date.dayOfWeek.ordinal]}"
                Label("$day  $weekday", MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), muted = true,
                    modifier = if (largeText) Modifier.padding(start = 10.dp) else Modifier)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SectionTitle(
                    heading,
                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                ) { s.open("daily") }
                Spacer(Modifier.weight(1f))
                if (!largeText && !(compact && guest)) dateOrLogin()
                SectionPlay(s, songs, "daily", heading, 48.dp, Modifier.testTag("daily-play"))
            }
            if (largeText && !guest) dateOrLogin()
            if (songs.isEmpty()) {
                StatusLine(s.songsStatus) { s.retry++ }
                return@Column
            }
            val state = rememberCarouselState { songs.size }
            // Multi-browse can expose two focal keylines of equal size. Overlap those
            // slots, then inset each follower so the first sleeve reads as the lead.
            val spacing = if (narrow) 8.dp else (-46).dp
            val height = if (largeText) 228.dp else if (compact) 168.dp else 244.dp
            val leadWidth =
                if (largeText) width else if (compact) minOf(220.dp, width * .62f) else width * if (narrow) .82f else .38f
            val peek = if (largeText) 40.dp else minOf(leadWidth * .66f, width - leadWidth - 8.dp)
            HorizontalMultiBrowseCarousel(
                state = state,
                preferredItemWidth = leadWidth,
                modifier = Modifier.fillMaxWidth().height(height),
                itemSpacing = if (compact) 8.dp else spacing,
                minSmallItemWidth = if (compact) peek else if (narrow) 40.dp else 114.dp,
                maxSmallItemWidth = if (compact) peek else if (narrow) 62.dp else 138.dp,
            ) { index ->
                val track = songs[index]
                val sleeve = track.sleeve
                val info = carouselItemDrawInfo
                val inset =
                    animateDpAsState(
                        if (compact || narrow || state.currentItem == index) 0.dp
                        else 8.dp - spacing,
                        MaterialTheme.motionScheme.fastSpatialSpec(),
                    )
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val fullWidth = maxWidth
                    SongActions(s, track, Modifier.fillMaxSize()) { menu ->
                        Box(
                            Modifier.fillMaxSize()
                                .layout { measurable, constraints ->
                                    val rect = info.maskRect
                                    val cut =
                                        inset.value
                                            .roundToPx()
                                            .coerceIn(0, (rect.width.roundToInt() - 1).coerceAtLeast(0))
                                    val visibleWidth =
                                        (rect.width.roundToInt() - cut).coerceIn(
                                            1,
                                            constraints.maxWidth,
                                        )
                                    val child =
                                        measurable.measure(
                                            constraints.copy(
                                                minWidth = visibleWidth,
                                                maxWidth = visibleWidth,
                                            )
                                        )
                                    layout(constraints.maxWidth, child.height) {
                                        child.placeRelative(rect.left.roundToInt() + cut, 0)
                                    }
                                }
                                .clip(RoundedCornerShape(19.dp))
                                .testTag("daily-card-$index")
                                .combinedClickable(role = Role.Button, onLongClick = menu, onLongClickLabel = "歌曲操作") { s.play(track, songs, "daily") }
                        ) {
                            Artwork(
                                sleeve,
                                Modifier.align(Alignment.Center)
                                    .wrapContentSize(unbounded = true)
                                    .requiredSize(fullWidth, height)
                                    .testTag("hero-cover-$index")
                                    .progressiveBottomBlur(s.trackPalette(sleeve) ?: sleeve.palette),
                                radius = 0.dp,
                                onPalette = { s.cacheTrackPalette(sleeve, it) },
                            )
                            val lead = state.currentItem == index
                            Column(
                                Modifier.align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        alpha = ((size.width - 37.dp.toPx()) / 26.dp.toPx()).coerceIn(0f, 1f)
                                    }
                                    .padding(
                                        horizontal = if (lead) 16.dp else 12.dp,
                                        vertical = if (lead && !compact) 12.dp else 7.dp,
                                    )
                            ) {
                                if (lead) {
                                    Label(
                                        track.name,
                                        MaterialTheme.typography.headlineLarge.copy(
                                            fontSize = if (largeText) 22.sp else if (compact) 24.sp else 32.sp,
                                            lineHeight = if (largeText) 26.sp else if (compact) 28.sp else 36.sp,
                                            fontWeight = FontWeight.Black,
                                        ),
                                        color = Color.White,
                                        maxLines = 2,
                                    )
                                    Label(track.artist, MaterialTheme.typography.labelMedium, color = Color.White)
                                } else {
                                    Label(track.name, MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold), color = Color.White)
                                    Label(track.artist, MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = .94f))
                                }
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
    val guest = s.nickname == null && s.repository is QrLoginRepository
    val subtitle = if (guest) "登录后同步" else "${s.likedCount} 首"
    Box(
        modifier
            .testTag("liked-tile")
            .clip(RoundedCornerShape(18.dp))
            .background(cs.secondaryContainer)
            .clickable(role = Role.Button) { if (guest) s.requestLogin() else s.open("liked") }
    ) {
        Box(
            Modifier.align(Alignment.BottomEnd)
                .offset(x = 6.dp, y = 12.dp)
                .size(76.dp)
                .rotate(-16f)
                .background(cs.secondary.copy(alpha = .21f), MaterialShapes.Heart.toShape())
        )
        if (horizontal) Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("我喜欢的音乐", MaterialTheme.typography.titleMedium, color = cs.onSecondaryContainer,
                modifier = Modifier.weight(1f), maxLines = 2)
            Label(subtitle, MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer)
        } else Column(
            Modifier.fillMaxHeight().padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Label("我喜欢的音乐", MaterialTheme.typography.titleMedium, color = cs.onSecondaryContainer)
            Label(
                subtitle,
                MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = cs.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun RecentPanel(s: PlayerState, t: IeyDensityTokens) {
    val songs = s.recent
    Column(
        Modifier.fillMaxWidth().testTag("recent-panel"),
        verticalArrangement =
            Arrangement.spacedBy(if (t.size == SizeClass.Compact) 8.dp else 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("最近听过") { s.open("recent") }
            Spacer(Modifier.weight(1f))
            if (songs.isNotEmpty()) SectionPlay(s, songs, "recent", "最近听过")
        }
        if (songs.isEmpty()) StatusLine(s.feedStatus[Feed.Recent] ?: "暂无最近播放") { s.retry++ }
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

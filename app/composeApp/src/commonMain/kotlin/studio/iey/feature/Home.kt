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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun HomePage(s: PlayerState, t: IeyDensityTokens, transport: TransportMotion) {
    val compact = t.size == SizeClass.Compact
    DailyCarousel(s, compact)
    LaunchedEffect(s, s.nickname, s.retry) { s.prepareFm() }
    if (compact) {
        Row(
            Modifier.fillMaxWidth().height(94.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioTile(s, transport, Modifier.weight(.58f).fillMaxHeight(), compact = true)
            LikedTile(s, Modifier.weight(.42f).fillMaxHeight())
        }
        RecentPanel(s, t)
    } else
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 650.dp) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    RadioTile(s, transport, Modifier.weight(.43f).fillMaxHeight())
                    Box(Modifier.weight(.57f)) { RecentPanel(s, t) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(30.dp)) {
                    RadioTile(s, transport)
                    RecentPanel(s, t)
                }
            }
        }
    PlaylistPreview(s, t)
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
        0f,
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
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        val narrow = width < 520.dp
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SectionTitle(
                    "今日推荐",
                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                ) { s.open("daily") }
                SectionPlay(s, songs, "daily", "今日推荐", 48.dp, Modifier.testTag("daily-play"))
                Spacer(Modifier.weight(1f))
                if (s.nickname == null && s.repository is QrLoginRepository) {
                    TextButton(onClick = s::requestLogin) { Text("登录看每日推荐") }
                } else Label(
                    "${date.month.ordinal + 1}月${date.day}日  星期${"一二三四五六日"[date.dayOfWeek.ordinal]}",
                    MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    muted = true,
                )
            }
            if (songs.isEmpty()) {
                StatusLine(s.songsStatus) { s.retry++ }
                return@Column
            }
            val state = rememberCarouselState { songs.size }
            // Multi-browse can expose two focal keylines of equal size. Overlap those
            // slots, then inset each follower so the first sleeve reads as the lead.
            val spacing = if (narrow) 8.dp else (-46).dp
            val height = if (compact) 168.dp else 244.dp
            val leadWidth =
                if (compact) minOf(220.dp, width * .62f) else width * if (narrow) .82f else .38f
            val peek = minOf(leadWidth * .66f, width - leadWidth - 8.dp)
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
                            .clickable(role = Role.Button) { s.play(track, songs, "daily") }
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
                        val palette = s.trackPalette(sleeve) ?: sleeve.palette
                        val paper = remember(palette, s.dark) { ambientScheme(palette, s.dark) }
                        Column(
                            Modifier.align(Alignment.BottomStart)
                                .fillMaxWidth(if (lead) .91f else 1f)
                                .graphicsLayer {
                                    alpha = ((size.width - 37.dp.toPx()) / 26.dp.toPx()).coerceIn(0f, 1f)
                                }
                                .then(
                                    if (lead) Modifier.background(
                                        paper.primaryContainer,
                                        RoundedCornerShape(topEnd = 30.dp),
                                    ) else Modifier
                                )
                                .padding(
                                    horizontal = if (lead) 16.dp else 12.dp,
                                    vertical = if (lead && !compact) 12.dp else 7.dp,
                                )
                        ) {
                            if (lead) {
                                Label(track.artist, MaterialTheme.typography.labelMedium,
                                    color = paper.onPrimaryContainer)
                                Label(
                                    track.name,
                                    MaterialTheme.typography.headlineLarge.copy(
                                        fontSize = if (compact) 24.sp else 36.sp,
                                        lineHeight = if (compact) 28.sp else 40.sp,
                                        fontWeight = FontWeight.Black,
                                    ),
                                    color = paper.onPrimaryContainer,
                                    maxLines = 2,
                                )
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

@Composable
private fun RadioTile(
    s: PlayerState,
    transport: TransportMotion,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val song = s.fmTrack
    val playing = s.fmActive && s.playing
    val phase = rememberMotionPhase(playing && !s.reduced && s.expansionTarget == 0f)
    val morph by
        animateFloatAsState(if (playing) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    Box(
        modifier
            .fillMaxWidth()
            .then(if (compact) Modifier else Modifier.heightIn(min = 174.dp))
            .testTag("fm-panel")
            .clip(RoundedCornerShape(20.dp))
            .background(cs.tertiaryContainer)
    ) {
        Box(
            Modifier.align(Alignment.CenterEnd)
                .offset(x = if (compact) 26.dp else 52.dp, y = (-18).dp)
                .size(if (compact) 102.dp else 212.dp)
                .graphicsLayer { rotationZ = (phase.value * 4) % 360 }
                .background(cs.tertiary.copy(alpha = .11f), MaterialShapes.SoftBurst.toShape())
        )
        Canvas(
            Modifier.align(Alignment.Center)
                .fillMaxWidth()
                .padding(start = if (compact) 14.dp else 20.dp, end = if (compact) 42.dp else 20.dp)
                .height(if (compact) 20.dp else 72.dp)
        ) {
            val ticks = if (compact) 34 else 57
            val mid = .46f + .04f * sin(phase.value * .5f)
            repeat(ticks) { i ->
                val x = i.toFloat() / (ticks - 1)
                val envelope = exp(-((x - mid) * 7).pow(2))
                val amplitude = .16f + .84f * abs(sin(x * 46f + phase.value * 2f))
                val half =
                    (if (compact) 1.dp else 2.dp).toPx() +
                        (if (i % 4 == 0) (if (compact) 2.dp else 4.dp).toPx() else 0f) +
                        size.height * .36f * envelope * amplitude
                drawLine(
                    cs.onTertiaryContainer.copy(alpha = .23f + .50f * envelope),
                    Offset(x * size.width, center.y - half),
                    Offset(x * size.width, center.y + half),
                    (if (compact) 1.5.dp else 2.dp).toPx(),
                    StrokeCap.Round,
                )
            }
            drawLine(
                cs.tertiary,
                Offset(mid * size.width, 1f),
                Offset(mid * size.width, size.height - 1f),
                (if (compact) 2.dp else 3.dp).toPx(),
                StrokeCap.Round,
            )
        }
        Label(
            "私人 FM",
            if (compact) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.titleLarge,
            color = cs.onTertiaryContainer,
            modifier =
                Modifier.padding(
                    start = if (compact) 14.dp else 20.dp,
                    top = if (compact) 10.dp else 16.dp,
                ),
        )
        Box(Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = 6.dp)) {
            Transport(
                playing,
                morph,
                if (playing) transport.phase else 0f,
                if (compact) 38.dp else 72.dp,
                description = if (playing) "暂停私人 FM" else "播放私人 FM",
                radio = true,
            ) {
                scope.launch { s.toggleFm() }
            }
        }
        if (compact) {
            var showActions by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.BottomStart)) {
                Row(
                    Modifier.clickable(enabled = song != null, role = Role.Button) {
                            showActions = true
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(
                        song?.name ?: if (s.fmLoading) "正在调频" else s.fmStatus,
                        MaterialTheme.typography.labelMedium,
                        color = cs.onTertiaryContainer,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (song != null)
                        Symbol(Glyph.Down, Modifier.size(12.dp), cs.onTertiaryContainer)
                }
                DropdownMenu(
                    expanded = showActions && song != null,
                    onDismissRequest = { showActions = false },
                    containerColor = cs.tertiaryContainer,
                ) {
                    if (song != null)
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            FmTrackActions(s, song, scope) { showActions = false }
                        }
                }
            }
        } else
            Row(
                Modifier.align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 12.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (song != null) {
                    Artwork(song.sleeve, Modifier.size(38.dp), radius = 9.dp)
                    Column(Modifier.weight(1f).padding(start = 3.dp)) {
                        Label(
                            song.name,
                            MaterialTheme.typography.titleSmall,
                            color = cs.onTertiaryContainer,
                        )
                        Label(
                            song.artist,
                            MaterialTheme.typography.bodySmall,
                            color = cs.onTertiaryContainer,
                        )
                    }
                    FmTrackActions(s, song, scope)
                } else
                    Label(
                        if (s.fmLoading) "正在调频" else s.fmStatus,
                        MaterialTheme.typography.bodySmall,
                        color = cs.onTertiaryContainer,
                    )
            }
    }
}

@Composable
private fun FmTrackActions(
    s: PlayerState,
    song: TrackSummary,
    scope: CoroutineScope,
    onAction: () -> Unit = {},
) {
    val liked = s.isLiked(song.id)
    FmAction(Glyph.Heart, if (liked) "取消喜欢 FM 曲目" else "喜欢 FM 曲目", liked) {
        scope.launch { s.favorite(song) }
        onAction()
    }
    FmAction(Glyph.Discard, "丢弃 FM 曲目") {
        scope.launch { s.advanceFm(true) }
        onAction()
    }
    FmAction(Glyph.Next, "下一首 FM") {
        scope.launch { s.advanceFm(false) }
        onAction()
    }
}

@Composable
private fun FmAction(icon: Glyph, label: String, filled: Boolean = true, click: () -> Unit) {
    Box(
        Modifier.size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = click)
            .semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Symbol(icon, Modifier.size(18.dp), MaterialTheme.colorScheme.onTertiaryContainer, filled)
    }
}

@Composable
private fun LikedTile(s: PlayerState, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .testTag("liked-tile")
            .clip(RoundedCornerShape(18.dp))
            .background(cs.secondaryContainer)
            .clickable { s.open("liked") }
    ) {
        Box(
            Modifier.align(Alignment.BottomEnd)
                .offset(x = 6.dp, y = 12.dp)
                .size(76.dp)
                .rotate(-16f)
                .background(cs.secondary.copy(alpha = .21f), MaterialShapes.Heart.toShape())
        )
        Column(
            Modifier.fillMaxHeight().padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Label("我喜欢的音乐", MaterialTheme.typography.titleMedium, color = cs.onSecondaryContainer)
            Label(
                "${s.likedCount} 首",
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
            SectionPlay(s, songs, "recent", "最近听过")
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

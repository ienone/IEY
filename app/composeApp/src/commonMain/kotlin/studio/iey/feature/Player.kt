@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.graphics.shapes.Morph
import kotlin.math.*
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

@Composable
internal fun Transport(
    playing: Boolean,
    morph: Float,
    phase: Float,
    size: Dp,
    description: String = if (playing) "暂停" else "播放",
    radio: Boolean = false,
    fill: Color = MaterialTheme.colorScheme.primary,
    ink: Color = MaterialTheme.colorScheme.onPrimary,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    toggle: () -> Unit,
) {
    val shape =
        remember(radio) {
            if (radio) Morph(MaterialShapes.Cookie12Sided, MaterialShapes.SoftBurst)
            else Morph(MaterialShapes.Square, MaterialShapes.Cookie12Sided)
        }
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by
        animateFloatAsState(if (pressed) .95f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .size(size)
            .alpha(if (enabled) 1f else .38f)
            .clickable(
                enabled = enabled,
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = toggle,
            )
            .semantics { contentDescription = description }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(if (radio) MaterialShapes.Circle.toShape() else RoundedCornerShape(28))
            .indication(interactions, LocalIndication.current),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            rotate(sin(phase * .3f) * 9 * morph) {
                scale(this.size.width, this.size.height, Offset.Zero) {
                    drawPath(shape.toPath(morph), if (radio) colors.tertiary else fill)
                }
            }
        }
        Symbol(
            if (playing) Glyph.Pause else Glyph.Play,
            Modifier.size(size * .42f),
            if (radio) colors.onTertiary else ink,
        )
    }
}

@Composable
internal fun Wave(
    fraction: Float,
    morph: Float,
    phase: Float,
    modifier: Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    remaining: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = RemainingTrackAlpha),
    amplitudeDp: Dp = 4.5.dp,
    strokeDp: Dp = 4.dp,
    showThumb: Boolean = true,
    seek: ((Float) -> Unit)? = null,
) {
    val onSeek by rememberUpdatedState(seek)
    var dragging by remember { mutableStateOf(false) }
    val waveScale by
        animateFloatAsState(if (dragging) 0f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    val inset = with(LocalDensity.current) { if (showThumb) 7.dp.toPx() else 0f }
    fun fractionAt(point: Float, width: Int) =
        ((point - inset) / (width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val scrub =
        if (seek == null) Modifier
        else
            Modifier.pointerInput(inset) {
                    detectTapGestures { onSeek?.invoke(fractionAt(it.x, size.width)) }
                }
                .pointerInput(inset) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ ->
                        change.consume()
                        onSeek?.invoke(fractionAt(change.position.x, size.width))
                    }
                }
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress {
                        onSeek?.invoke(it.coerceIn(0f, 1f))
                        true
                    }
                }
    Canvas(modifier.height(if (showThumb) 48.dp else 10.dp).then(scrub)) {
        val width = (size.width - 2 * inset).coerceAtLeast(0f)
        val end = width * fraction.coerceIn(0f, 1f)
        val y = center.y
        drawLine(
            remaining,
            Offset(inset + end, y),
            Offset(inset + width, y),
            strokeDp.toPx(),
            StrokeCap.Round,
        )
        val amplitude = amplitudeDp.toPx() * morph * waveScale.coerceIn(0f, 1f)
        if (amplitude < .01f) {
            drawLine(
                accent,
                Offset(inset, y),
                Offset(inset + end, y),
                strokeDp.toPx(),
                StrokeCap.Round,
            )
        } else {
            val wave = Path()
            val period = 3.8.dp.toPx()
            for (x in 0..end.toInt()) {
                val py = y + sin(x / period - phase * 2) * amplitude
                if (x == 0) wave.moveTo(inset, py) else wave.lineTo(inset + x, py)
            }
            drawPath(wave, accent, style = Stroke(strokeDp.toPx(), cap = StrokeCap.Round))
        }
        if (showThumb) {
            drawCircle(accent, inset, Offset(inset + end, y))
        }
    }
}

@Composable
internal fun rememberMotionPhase(active: Boolean): State<Float> {
    val elapsed = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (active) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                elapsed.floatValue += ((now - previous) / 1e9f).coerceIn(0f, .1f)
                previous = now
            }
        }
    }
    return elapsed
}

internal class TransportMotion(morph: State<Float>, phase: State<Float>) {
    val morph by morph
    val phase by phase
}

@Composable
internal fun rememberTransportMotion(s: PlayerState): TransportMotion {
    val morph =
        animateFloatAsState(
            if (s.playing) 1f else 0f,
            MaterialTheme.motionScheme.defaultSpatialSpec(),
        )
    val phase = rememberMotionPhase(s.playing && !s.reduced)
    return remember(morph, phase) { TransportMotion(morph, phase) }
}

@Composable
private fun Lyrics(s: PlayerState, compact: Boolean) {
    val lines = s.verses?.lines
    if (lines.isNullOrEmpty()) {
        Label(
            if (s.lyricsFailed) "歌词加载失败" else if (lines == null) "正在加载歌词" else "暂无歌词",
            muted = true,
        )
        return
    }
    val position = s.positionMs
    val beat = lines.indexOfLast { it.startMs <= position }
    val lineHeight = if (compact) 32.dp else 48.dp
    val gap = if (compact) 8.dp else 18.dp
    val distance = with(LocalDensity.current) { (lineHeight + gap).toPx() }
    val scroll = remember(s.track?.id) { Animatable(0f) }
    var previous by remember(s.track?.id) { mutableIntStateOf(beat) }
    val motion = MaterialTheme.motionScheme
    LaunchedEffect(beat) {
        if (beat != previous) {
            previous = beat
            scroll.snapTo(distance)
            scroll.animateTo(0f, motion.defaultSpatialSpec())
        }
    }
    Column(
        Modifier.fillMaxWidth().testTag("lyric-stack").graphicsLayer {
            translationY = scroll.value
        },
        verticalArrangement = Arrangement.spacedBy(gap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (delta in -2..2) {
            val line = lines.getOrNull(beat + delta)
            if (line == null) {
                Spacer(Modifier.height(lineHeight))
                continue
            }
            val ink = MaterialTheme.colorScheme.onSurface
            Text(
                buildAnnotatedString {
                    if (delta == 0) {
                        val activeColor = MaterialTheme.colorScheme.primary
                        if (line.words.isEmpty())
                            withStyle(SpanStyle(color = activeColor)) { append(line.text) }
                        else
                            line.words.forEach { word ->
                                withStyle(
                                    SpanStyle(
                                        color = if (word.startMs <= position) activeColor else ink
                                    )
                                ) {
                                    append(word.text)
                                }
                            }
                    } else append(line.text)
                },
                fontSize = when {
                    delta == 0 && compact -> 28.sp
                    delta == 0 -> 40.sp
                    compact -> 18.sp
                    else -> 25.sp
                },
                fontWeight = if (delta == 0) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().heightIn(min = lineHeight),
                textAlign = TextAlign.Start,
                maxLines = if (delta == 0) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                lineHeight = if (delta == 0) (if (compact) 34 else 48).sp else (if (compact) 26 else 36).sp,
                color =
                    ink.copy(
                        alpha =
                            if (delta == 0) 1f else if (abs(delta) == 1) .78f else OuterLyricAlpha
                    ),
            )
        }
    }
}

internal const val OuterLyricAlpha = .60f
internal const val RemainingTrackAlpha = .64f
internal val CompactTabsHeight = 64.dp

internal class PlayerDockLayout(private val compact: Boolean, collapseProgress: Float) {
    val height = if (compact) 56.dp else 74.dp
    val tabsVisibleHeight = CompactTabsHeight * (1f - collapseProgress)
    val bottom = if (compact) lerp(CompactTabsHeight + 4.dp, 8.dp, collapseProgress) else 12.dp
    val sideInset = lerp(8.dp, 16.dp, collapseProgress)
    val corner = if (compact) lerp(16.dp, 28.dp, collapseProgress) else 32.dp

    fun contentBottom(hasTrack: Boolean) =
        when {
            hasTrack -> bottom + height + if (compact) 4.dp else 12.dp
            compact -> tabsVisibleHeight
            else -> 0.dp
        }
}

@Composable
internal fun BoxWithConstraintsScope.NowPlayingStage(
    s: PlayerState,
    t: IeyDensityTokens,
    palette: AmbientPalette,
    dock: PlayerDockLayout,
    transport: TransportMotion,
    progress: Float,
    back: Float,
    onDrag: (Float) -> Unit,
    settle: (Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val compact = t.size == SizeClass.Compact
    val w = maxWidth
    val h = maxHeight
    val dockW = if (compact) w - dock.sideInset * 2 else minOf(w - 24.dp, 1024.dp)
    val scope = rememberCoroutineScope()
    val dockH = dock.height
    val dockY = h - dockH - dock.bottom
    val p = progress.coerceIn(0f, 1f)
    val x = lerp((w - dockW) / 2, 0.dp, p) + w * (.09f * back)
    val y = lerp(dockY, 0.dp, p) + h * (.047f * back)
    val perspective = 1f - .10f * back
    val width = lerp(dockW, w, p) * perspective
    val height = lerp(dockH, h, p) * (1f - .095f * back)
    val spatial = MaterialTheme.motionScheme
    val morph = transport.morph
    val phase = transport.phase
    val shape = RoundedCornerShape(dock.corner * (1f - p) + 44.dp * back)
    val dockColor =
        if (compact)
            androidx.compose.ui.graphics.lerp(cs.surfaceContainerHigh, cs.primaryContainer, .56f)
        else cs.surfaceContainerHigh
    val travel = with(LocalDensity.current) { dockY.toPx().coerceAtLeast(1f) }
    val drag = rememberDraggableState { delta -> onDrag(-delta / travel) }
    val current = s.track ?: return
    val fraction = (s.positionMs.toFloat() / current.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)

    Box(
        Modifier.offset(x, y)
            .size(width, height)
            .testTag("player-surface")
            .clip(shape)
            .background(androidx.compose.ui.graphics.lerp(dockColor, cs.surfaceContainerHighest, p))
            .draggable(drag, Orientation.Vertical, onDragStopped = { settle(-it / travel) })
    ) {
        if (p > 0f) {
            Box(Modifier.fillMaxSize().alpha(p)) {
                AmbientFlowBackground(
                    palette,
                    s.dark,
                    s.style,
                    s.reduced,
                    true,
                    s.playing,
                    Modifier.fillMaxSize(),
                )
            }
        }
        val split = w >= 780.dp && !s.lyrics
        val short = h < 660.dp
        val controlBudget = if (short) 253.dp else 310.dp
        val stageWidth = if (split) minOf(w, 1120.dp) else w
        val gap = 64.dp
        val lane = if (split) (stageWidth - gap) / 2 else w
        val stageLeft = (w - stageWidth) / 2
        val artSize =
            minOf(lane - 48.dp, h * .46f, (h - controlBudget - 60.dp).coerceAtLeast(52.dp), 414.dp)
        val artTop = ((h - artSize - controlBudget) / 2).coerceAtLeast(if (short) 42.dp else 54.dp)
        val artLeft = stageLeft + (lane - artSize) / 2
        val start = if (compact) 40.dp else 52.dp
        val artTravel = LinearOutSlowInEasing.transform(((p - .16f) / .84f).coerceIn(0f, 1f))
        val sleeve = lerp(start, artSize * perspective, artTravel)
        val sleeveTop = lerp((dockH - start) / 2, artTop, artTravel)
        val sleeveLeft = lerp(10.dp, artLeft * perspective, artTravel)
        val expandedAlpha = ((p - .54f) / .46f).coerceIn(0f, 1f)
        val focusLyrics = s.lyrics && p >= .54f
        if (expandedAlpha > 0f) {
            Box(Modifier.padding(start = 8.dp, top = 6.dp).alpha(expandedAlpha)) {
                Action(
                    Glyph.Down,
                    "收起舞台",
                    { s.expansionTarget = 0f },
                    tone = ActionTone.Ghost,
                    size = 48.dp,
                )
            }
            if (split) {
                Box(
                    Modifier.offset(x = (stageLeft + lane + gap) * (width / w))
                        .width(lane * (width / w))
                        .fillMaxHeight()
                        .alpha(expandedAlpha),
                    contentAlignment = Alignment.Center,
                ) {
                    Lyrics(s, false)
                }
            }
            val center = sleeveLeft + sleeve / 2
            val controlsWidth = minOf(lane - 40.dp, 380.dp, center * 2, (width - center) * 2)
            val controlTop = sleeveTop + sleeve + if (short) 6.dp else 16.dp
            val scale = ((height - controlTop) / (controlBudget - 12.dp)).coerceIn(.42f, 1f)
            Column(
                Modifier.offset(sleeveLeft + (sleeve - controlsWidth) / 2, controlTop)
                    .width(controlsWidth)
                    .graphicsLayer {
                        alpha = expandedAlpha
                        transformOrigin = TransformOrigin(.5f, 0f)
                        scaleX = scale
                        scaleY = scale
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TrackTitle(
                    current.name,
                    s.playing,
                    Modifier.fillMaxWidth().testTag("stage-title"),
                    style =
                        MaterialTheme.typography.headlineLarge.copy(textAlign = TextAlign.Start, fontWeight = FontWeight.Black),
                )
                Label(
                    current.artist,
                    MaterialTheme.typography.bodySmall,
                    muted = true,
                    modifier = Modifier.fillMaxWidth().testTag("stage-artist"),
                )
                Spacer(Modifier.height(if (short) 2.dp else 10.dp))
                Wave(fraction, morph.coerceIn(0f, 1f), phase, Modifier.fillMaxWidth()) {
                    s.seekMs((it * current.durationMs).toLong())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TimeLabel(s.seconds)
                    TimeLabel(current.seconds)
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = if (short) 2.dp else 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Action(
                        Glyph.Previous,
                        "上一首",
                        { s.skip(-1) },
                        tone = ActionTone.Primary,
                        shape = RoundedCornerShape(28.dp, 10.dp, 10.dp, 28.dp),
                        size = 56.dp,
                        iconSize = 28.dp,
                    )
                    Transport(s.playing, morph.coerceIn(0f, 1f), phase, 80.dp) {
                        s.togglePlayback()
                    }
                    Action(
                        Glyph.Next,
                        "下一首",
                        { s.skip(1) },
                        tone = ActionTone.Primary,
                        shape = RoundedCornerShape(10.dp, 28.dp, 28.dp, 10.dp),
                        size = 56.dp,
                        iconSize = 28.dp,
                    )
                }
                Row(
                    Modifier.padding(top = if (short) 2.dp else 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val liked = s.isLiked(current.id)
                    IconToggleButton(
                        checked = liked,
                        onCheckedChange = { scope.launch { s.favorite() } },
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "喜欢这首歌" },
                    ) {
                        Symbol(
                            Glyph.Heart,
                            Modifier.size(26.dp),
                            if (liked) cs.primary else cs.onSurface,
                            filled = liked,
                        )
                    }
                    Action(
                        if (s.lyrics) Glyph.Cover else Glyph.Lyrics,
                        if (s.lyrics) "返回封面" else "切换歌词",
                        { s.lyrics = !s.lyrics },
                        tone = ActionTone.Ghost,
                        size = 48.dp,
                        iconSize = 26.dp,
                    )
                    Action(
                        Glyph.Info,
                        "音频信息",
                        { s.audioInfo = true },
                        tone = ActionTone.Ghost,
                        size = 48.dp,
                        iconSize = 26.dp,
                    )
                    Action(
                        Glyph.Queue,
                        "待播队列",
                        { s.queue = true },
                        tone = ActionTone.Ghost,
                        size = 48.dp,
                        iconSize = 26.dp,
                    )
                }
            }
        }
        var swipe by remember { mutableFloatStateOf(0f) }
        val offset by animateFloatAsState(swipe, spatial.fastSpatialSpec())
        val switchLabel = if (focusLyrics) "点按歌词返回封面" else "点按封面查看歌词"
        Box(
            Modifier.offset(sleeveLeft, sleeveTop)
                .size(sleeve)
                .graphicsLayer { translationX = offset }
                .testTag("travel-sleeve")
                .then(
                    if (p == 1f)
                        Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                            ) {
                                s.lyrics = !s.lyrics
                            }
                            .semantics { contentDescription = switchLabel }
                    else Modifier
                )
                .pointerInput(p == 1f) {
                    if (p == 1f)
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (abs(swipe) > size.width * .14f) s.skip(if (swipe < 0) 1 else -1)
                                swipe = 0f
                            },
                            onDragCancel = { swipe = 0f },
                        ) { change, delta ->
                            change.consume()
                            swipe += delta
                        }
                }
                .clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            if (!focusLyrics) {
                // A little of the record slips out of its sleeve as the stage opens.
                val reveal = artTravel * (.10f + .09f * morph.coerceIn(0f, 1f))
                val recordSize = sleeve * (1f - reveal)
                if (artTravel > 0f) {
                    Canvas(Modifier.align(Alignment.CenterEnd).size(recordSize)) {
                        val r = size.minDimension / 2f
                        drawCircle(Color(0xff252328), r)
                        for (groove in 1..9) {
                            drawCircle(cs.primary.copy(alpha = .24f), r * (.48f + groove * .05f),
                                style = Stroke(width = 1.dp.toPx()))
                        }
                        drawCircle(cs.primaryContainer, r * .37f)
                    }
                }
                Artwork(
                    current.sleeve,
                    Modifier.align(Alignment.CenterStart).size(recordSize),
                    lerp(start / 2, lerp(28.dp, 12.dp, morph.coerceIn(0f, 1f)), artTravel),
                    onPalette = { s.acceptPalette(current.sleeve, it) },
                )
            }
            if (focusLyrics) Lyrics(s, true)
        }
        val dockAlpha = (1f - p / .16f).coerceIn(0f, 1f)
        if (dockAlpha > 0f) {
            Box(Modifier.fillMaxWidth().height(dockH).alpha(dockAlpha)) {
                val controls =
                    Modifier.fillMaxSize()
                        .clickable { s.expansionTarget = 1f }
                        .padding(start = start + 22.dp, end = 12.dp)
                if (compact) MiniPlayer(s, morph, phase, fraction, controls)
                else FloatingPlayerDock(s, morph, phase, controls)
            }
        }
    }
}

@Composable
private fun MiniPlayer(
    s: PlayerState,
    morph: Float,
    phase: Float,
    fraction: Float,
    modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f).testTag("dock-title")) {
            Label(
                s.track?.name.orEmpty(),
                MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
            )
            Label(
                s.track?.artist.orEmpty(),
                MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            Wave(
                fraction,
                morph.coerceIn(0f, 1f),
                phase,
                Modifier.fillMaxWidth().testTag("mini-wave"),
                accent = cs.primary,
                remaining = cs.onSurfaceVariant.copy(alpha = .38f),
                amplitudeDp = 1.5.dp,
                strokeDp = 2.dp,
                showThumb = false,
            )
        }
        Transport(
            s.playing,
            morph.coerceIn(0f, 1f),
            phase,
            40.dp,
        ) {
            s.togglePlayback()
        }
        Action(Glyph.Next, "下一首", { s.skip(1) }, tone = ActionTone.Ghost, size = 36.dp)
    }
}

@Composable
private fun FloatingPlayerDock(s: PlayerState, morph: Float, phase: Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val song = s.track ?: return
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val roomy = maxWidth >= 620.dp
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (roomy) 8.dp else 2.dp),
        ) {
            DockTitle(s)
            val liked = s.isLiked(song.id)
            DockAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢这首歌", filled = liked) {
                scope.launch { s.favorite() }
            }
            if (roomy)
                Label(
                    timestamp(s.seconds),
                    MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurface,
                )
            Wave(
                (s.positionMs.toFloat() / song.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f),
                morph.coerceIn(0f, 1f),
                phase,
                Modifier.weight(if (roomy) 1.35f else .6f),
                accent = cs.primary,
                remaining = cs.onSurfaceVariant.copy(alpha = .65f),
                amplitudeDp = 2.5.dp,
            ) {
                s.seekMs((it * song.durationMs).toLong())
            }
            if (roomy)
                Label(
                    timestamp(song.seconds),
                    MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurface,
                )
            DockAction(Glyph.Previous, "上一首") { s.skip(-1) }
            Transport(
                s.playing,
                morph.coerceIn(0f, 1f),
                phase,
                44.dp,
                fill = cs.primary,
                ink = cs.onPrimary,
            ) {
                s.togglePlayback()
            }
            DockAction(Glyph.Next, "下一首") { s.skip(1) }
            DockAction(Glyph.Queue, "待播队列") { s.queue = true }
            DockAction(Glyph.Lyrics, "打开歌词") {
                s.lyrics = true
                s.expansionTarget = 1f
            }
        }
    }
}

@Composable
private fun DockAction(icon: Glyph, label: String, filled: Boolean = true, click: () -> Unit) {
    Box(
        Modifier.size(34.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .clickable(role = Role.Button, onClick = click)
            .semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Symbol(icon, Modifier.size(19.dp), MaterialTheme.colorScheme.onSurface, filled)
    }
}

@Composable
private fun RowScope.DockTitle(s: PlayerState) {
    Column(Modifier.weight(1f).testTag("dock-title")) {
        Label(
            s.track?.name.orEmpty(),
            MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Label(
            s.track?.artist.orEmpty(),
            MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

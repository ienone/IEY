@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*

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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.graphics.shapes.Morph
import kotlin.math.*
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.LocalWindowDragArea
import studio.iey.navigation.WindowControlsInset
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

private val playbackMorph by lazy { Morph(MaterialShapes.Square, MaterialShapes.Cookie12Sided) }
private val radioMorph by lazy { Morph(MaterialShapes.Cookie12Sided, MaterialShapes.SoftBurst) }

@Composable
internal fun Transport(
    playing: Boolean,
    morph: Float,
    phase: () -> Float,
    size: Dp,
    description: String = if (playing) "暂停" else "播放",
    radio: Boolean = false,
    fill: Color = MaterialTheme.colorScheme.primary,
    ink: Color = MaterialTheme.colorScheme.onPrimary,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    playbackFraction: (() -> Float)? = null,
    toggle: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by
        animateFloatAsState(if (pressed) .95f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    val progress = rememberUpdatedState(morph)
    val outline = if (morph == 0f && playbackFraction == null) {
        if (radio) MaterialShapes.Cookie12Sided.toShape() else MaterialShapes.Square.toShape()
    } else remember(radio) {
        val shape = if (radio) radioMorph else playbackMorph
        androidx.compose.foundation.shape.GenericShape { bounds, _ ->
            val path = shape.toPath(progress.value)
            path.transform(Matrix().apply { scale(bounds.width, bounds.height) })
            addPath(path)
        }
    }
    val angle = { sin(phase() * .3f) * 9 * morph }
    ControlHint(description) {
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
                    rotationZ = angle()
                }
                .clip(outline)
                .background(fill)
                .then(if (playbackFraction == null) Modifier else Modifier.drawWithCache {
                    val inset = 3.dp.toPx()
                    val edge = (if (radio) radioMorph else playbackMorph).toPath(progress.value.coerceIn(0f, 1f))
                    edge.transform(Matrix().apply {
                        translate(inset, inset)
                        scale(this@drawWithCache.size.width - 2 * inset, this@drawWithCache.size.height - 2 * inset)
                    })
                    val measure = PathMeasure().apply { setPath(edge, true) }
                    val played = Path()
                    val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
                    onDrawBehind {
                        drawPath(edge, ink.copy(alpha = .23f), style = stroke)
                        played.reset()
                        measure.getSegment(0f, measure.length * playbackFraction().coerceIn(0f, 1f), played, true)
                        drawPath(played, ink, style = stroke)
                    }
                })
                .indication(interactions, LocalIndication.current),
            contentAlignment = Alignment.Center,
        ) {
            Symbol(
                if (playing) Glyph.Pause else Glyph.Play,
                Modifier.size(size * .42f).graphicsLayer { rotationZ = -angle() },
                ink,
            )
        }
    }
}

@Composable
internal fun Wave(
    fraction: () -> Float,
    morph: Float,
    phase: () -> Float,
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
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction(), 0f..1f)
                    setProgress {
                        onSeek?.invoke(it.coerceIn(0f, 1f))
                        true
                    }
                }
    val wave = remember { Path() }
    Canvas(modifier.height(if (showThumb) 48.dp else 10.dp).then(scrub)) {
        val width = (size.width - 2 * inset).coerceAtLeast(0f)
        val end = width * fraction().coerceIn(0f, 1f)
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
            wave.reset()
            val period = 3.8.dp.toPx()
            val angle = phase() * 2
            val step = (PI.toFloat() / 2) * period
            var x = 0f
            var height = y + sin(-angle) * amplitude
            var slope = cos(-angle) * amplitude / period
            wave.moveTo(inset, height)
            // Match the position and slope at both ends of each quarter-wave.
            while (x < end) {
                val next = minOf(x + step, end)
                val theta = next / period - angle
                val nextHeight = y + sin(theta) * amplitude
                val nextSlope = cos(theta) * amplitude / period
                val third = (next - x) / 3f
                wave.cubicTo(inset + x + third, height + third * slope,
                    inset + next - third, nextHeight - third * nextSlope, inset + next, nextHeight)
                x = next
                height = nextHeight
                slope = nextSlope
            }
            drawPath(wave, accent, style = Stroke(strokeDp.toPx(), cap = StrokeCap.Round))
        }
        if (showThumb) {
            drawCircle(accent, inset, Offset(inset + end, y))
        }
    }
}

internal class TransportMotion(morph: State<Float>, phase: State<Float>) {
    val morph by morph
    val phase = { phase.value }
}

@Composable
internal fun rememberTransportMotion(s: PlayerState): TransportMotion {
    val morph =
        animateFloatAsState(
            if (s.playing) 1f else 0f,
            MaterialTheme.motionScheme.defaultSpatialSpec(),
        )
    val phase = rememberMotionPhase(s.track != null && s.playing && !s.reduced)
    return remember(morph, phase) { TransportMotion(morph, phase) }
}

internal const val OuterLyricAlpha = .69f
internal const val RemainingTrackAlpha = .64f
internal val CompactTabsHeight = 64.dp

internal class PlayerDockLayout(private val compact: Boolean, collapseProgress: Float, fontScale: Float = 1f) {
    val height = (if (compact) 56.dp else 74.dp) + 36.dp * (fontScale - 1f).coerceAtLeast(0f)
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

// Size the request from the fully opened window, before the dock starts moving.
internal fun playerCoverPixels(width: Dp, height: Dp, density: Density): Int = with(density) {
    val cover = if (width >= 600.dp && height <= 540.dp && width >= height * 1.35f)
        minOf(414.dp, height - 84.dp, (minOf(width - 48.dp, 1000.dp) - 28.dp) * .45f)
    else minOf(414.dp, width - 48.dp, height * .46f)
    ((cover.roundToPx() + 127) / 128).coerceAtLeast(1) * 128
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
    coverPixels: Int,
    expandedWidth: Dp = maxWidth,
    expandedHeight: Dp = maxHeight,
) {
    val cs = MaterialTheme.colorScheme
    val compact = t.size == SizeClass.Compact
    val w = maxWidth
    val h = maxHeight
    val dockW = if (compact) w - dock.sideInset * 2 else minOf(w - 24.dp, 1024.dp)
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
    val position = rememberDisplayPosition(s)
    val fraction = remember(position, current.durationMs) {
        { (position().toFloat() / current.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) }
    }

    Box(
        Modifier.offset(x, y)
            .size(width, height)
            .testTag("player-surface")
            .clip(shape)
            .background(androidx.compose.ui.graphics.lerp(dockColor, cs.surfaceContainerHighest, p))
            .draggable(drag, Orientation.Vertical, onDragStopped = { settle(-it / travel) })
    ) {
        if (p > 0f) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = p
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }) {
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
        val landscape = expandedWidth >= 600.dp && expandedHeight <= 540.dp && expandedWidth >= expandedHeight * 1.35f
        val split = !landscape && expandedWidth >= 780.dp && (s.showSideLyrics || !s.showPlayerTools)
        val showFocusedLyrics = s.lyrics && (s.showPlayerTools || !split)
        val focus by animateFloatAsState(if (showFocusedLyrics) 1f else 0f,
            if (s.reduced) snap() else spatial.defaultSpatialSpec(), label = "歌词视图")
        val focusProgress = focus.coerceIn(0f, 1f)
        val short = expandedHeight < 660.dp
        val fontScale = LocalDensity.current.fontScale
        val expectedControls = (if (short) 281.dp else 336.dp) + 178.dp * (fontScale - 1f).coerceAtLeast(0f)
        var measuredControls by remember(current.id, expandedWidth, expandedHeight, fontScale, s.lyrics) { mutableIntStateOf(0) }
        val controlBudget = maxOf(expectedControls, with(LocalDensity.current) { measuredControls.toDp() } + 28.dp)
        val stageWidth = when {
            landscape -> minOf(expandedWidth - 48.dp, 1000.dp)
            split -> lerp(minOf(expandedWidth, 1120.dp), expandedWidth, focusProgress)
            else -> expandedWidth
        }
        val gap = if (landscape) 28.dp else 64.dp
        val lane = when {
            landscape -> (stageWidth - gap) * .45f
            split -> lerp((minOf(expandedWidth, 1120.dp) - gap) / 2, expandedWidth, focusProgress)
            else -> expandedWidth
        }
        val stageLeft = (expandedWidth - stageWidth) / 2
        val artSize = if (landscape) minOf(lane, (expandedHeight - 84.dp).coerceAtLeast(48.dp), 414.dp) else
            minOf(lane - 48.dp, expandedHeight * .46f, (expandedHeight - controlBudget - 60.dp).coerceAtLeast(52.dp), 414.dp)
        val artTop = if (landscape) (expandedHeight - artSize) / 2 else
            ((expandedHeight - artSize - controlBudget) / 2).coerceAtLeast(if (short) 42.dp else 54.dp)
        val artLeft = stageLeft + (lane - artSize) / 2
        val start = if (compact) 40.dp else 52.dp
        val artTravel = LinearOutSlowInEasing.transform(((p - .16f) / .84f).coerceIn(0f, 1f))
        val sleeve = lerp(start, artSize * perspective, artTravel)
        val sleeveTop = lerp((dockH - start) / 2, artTop, artTravel)
        val sleeveLeft = lerp(if (compact) 14.dp else 19.dp, artLeft * (width / expandedWidth), artTravel)
        val expandedAlpha = ((p - .54f) / .46f).coerceIn(0f, 1f)
        val focusLyrics = showFocusedLyrics && p >= .54f
        // Prepare the controls during cover travel, before the lyrics enter. Keep the
        // invisible controls out of hit testing and accessibility until the fade begins.
        if (p > .28f) {
            if (expandedAlpha > 0f) {
                val dragArea = LocalWindowDragArea.current
                dragArea?.invoke(Modifier.fillMaxWidth().height(56.dp))
                Box(Modifier.padding(start = if (dragArea == null) 8.dp else WindowControlsInset, top = 6.dp).alpha(expandedAlpha)) {
                    Action(
                        Glyph.Down,
                        "收起舞台",
                        { s.expansionTarget = 0f },
                        tone = ActionTone.Ghost,
                        size = 48.dp,
                    )
                }
            }
            val center = sleeveLeft + sleeve / 2
            val controlsWidth = if (landscape) minOf(stageWidth - lane - gap, 452.dp) else
                minOf(lane - 40.dp, maxOf(380.dp, artSize), center * 2, (width - center) * 2)
            val controlTop = sleeveTop + sleeve + if (short) 6.dp else 16.dp
            val scrollControls = landscape || p >= .999f && (fontScale > 1.25f || h < 500.dp)
            val controlArea = if (landscape) {
                val controlsLeft = stageLeft + lane + gap + (stageWidth - lane - gap - controlsWidth) / 2
                Modifier.offset(x = controlsLeft * (width / expandedWidth)).width(controlsWidth * (width / expandedWidth))
                    .fillMaxHeight().padding(top = 48.dp, bottom = 12.dp)
            } else if (scrollControls) {
                Modifier.offset(x = sleeveLeft + (sleeve - controlsWidth) / 2).width(controlsWidth).fillMaxHeight()
                    .layout { measurable, constraints ->
                        val bottom = 8.dp.roundToPx()
                        val body = measurable.measure(constraints.copy(minHeight = 0,
                            maxHeight = (constraints.maxHeight - 54.dp.roundToPx() - bottom).coerceAtLeast(0)))
                        layout(body.width, constraints.maxHeight) {
                            val y = minOf(controlTop.roundToPx(), constraints.maxHeight - bottom - body.height)
                            body.place(0, y.coerceAtLeast(0))
                        }
                    }
            } else {
                val scale = ((height - controlTop) / (controlBudget - 12.dp)).coerceIn(.42f, 1f)
                Modifier.offset(sleeveLeft + (sleeve - controlsWidth) / 2, controlTop).width(controlsWidth).graphicsLayer {
                    transformOrigin = TransformOrigin(.5f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
            }
            Box(controlArea.revealControls(expandedAlpha), contentAlignment = Alignment.Center) {
                StageControls(s, current, morph.coerceIn(0f, 1f), phase, fraction, short, landscape, split, scrollControls,
                    onMeasured = if (scrollControls && !landscape && p >= .999f) { size -> measuredControls = size } else null)
            }
        }
        var swipe by remember { mutableFloatStateOf(0f) }
        val offset by animateFloatAsState(swipe, spatial.fastSpatialSpec())
        val coverInteractive = p == 1f && !focusLyrics && (s.showPlayerTools || !split)
        Box(
            Modifier.offset(sleeveLeft, sleeveTop)
                .size(sleeve)
                .graphicsLayer { translationX = offset; alpha = 1f - focusProgress * expandedAlpha }
                .testTag("travel-sleeve")
                .then(
                    if (coverInteractive)
                        Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                            ) {
                                s.lyrics = !s.lyrics
                            }
                            .semantics { contentDescription = "点按封面查看歌词" }
                    else Modifier
                )
                .pointerInput(coverInteractive) {
                    if (coverInteractive)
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
            // Keep the current cover decoded while the lyrics-only view is visible.
            // The sleeve closes over the record when playback resumes.
            val reveal = (.16f + .03f * artTravel) * (1f - morph.coerceIn(0f, 1f))
            val recordSize = sleeve * (1f - reveal)
            if (reveal > 0f) {
                Canvas(Modifier.align(Alignment.CenterEnd).size(recordSize).testTag("paused-record")) {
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
                Modifier.align(Alignment.CenterStart).size(recordSize).testTag("stage-art"),
                lerp(5.dp, 10.dp, artTravel),
                decodePixels = coverPixels,
                onPalette = { s.acceptPalette(current.sleeve, it) },
            )
        }
        if (expandedAlpha > 0f && (split || focusProgress > 0f || focusLyrics)) {
            // Lay out the lyrics at their destination size. Reflowing each line while the
            // dock grows also restarts the scroll that keeps the current lyric in focus.
            val fullWidth = if (landscape) lane else minOf(expandedWidth - 24.dp, 568.dp)
            val fullLeft = if (landscape) stageLeft else (expandedWidth - fullWidth) / 2
            val fullBottom = if (landscape) expandedHeight - 12.dp else artTop + artSize
            val sideLane = (minOf(expandedWidth, 1120.dp) - gap) / 2
            val sideLeft = (expandedWidth + gap) / 2
            val amount = if (split) focusProgress else 1f
            val top = lerp(0.dp, 56.dp, amount)
            val lyricWidth = lerp(sideLane, fullWidth, amount)
            val lyricHeight = (lerp(expandedHeight, fullBottom, amount) - top).coerceAtLeast(0.dp)
            val scale = minOf(width / expandedWidth, height / expandedHeight)
            val center = (lerp(sideLeft, fullLeft, amount) + lyricWidth / 2) * (width / expandedWidth)
            Box(Modifier.offset(center - lyricWidth * scale / 2, top * scale)
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .size(lyricWidth, lyricHeight)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    // The lyric list already composites its edge mask into a single layer.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = expandedAlpha * if (split) 1f else focusProgress
                }, contentAlignment = Alignment.Center) {
                Lyrics(s, compact = !split)
            }
        }
        val dockAlpha = (1f - p / .16f).coerceIn(0f, 1f)
        if (dockAlpha > 0f) {
            Box(Modifier.fillMaxWidth().height(dockH).alpha(dockAlpha)) {
                val controls =
                    Modifier.fillMaxSize()
                        .clickable(interactionSource = null, indication = null, onClickLabel = "展开播放器") { s.expansionTarget = 1f }
                        .padding(start = start + if (compact) 21.dp else 31.dp, end = if (compact) 7.dp else 12.dp)
                if (compact) MiniPlayer(s, morph, phase, fraction, controls, showVolume = dockW >= 432.dp)
                else FloatingPlayerDock(s, morph, phase, fraction, controls)
            }
        }
    }
}

private fun Modifier.revealControls(opacity: Float): Modifier =
    if (opacity > 0f) alpha(opacity)
    else clearAndSetSemantics { hideFromAccessibility() }.layout { child, constraints ->
        val body = child.measure(constraints)
        layout(body.width, body.height) {}
    }

@Composable
private fun transportNeighbor(s: PlayerState): Modifier {
    val squeeze = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(s.playing) }
    LaunchedEffect(s.playing, s.reduced) {
        val changed = previous != s.playing
        previous = s.playing
        if (changed && !s.reduced) {
            squeeze.animateTo(.9f, tween(65))
            squeeze.animateTo(1f, spring(dampingRatio = .68f, stiffness = 550f))
        } else squeeze.snapTo(1f)
    }
    return Modifier.graphicsLayer { scaleX = squeeze.value; scaleY = 1f + (1f - scaleX) * .35f }
}

@Composable
private fun StageControls(s: PlayerState, current: TrackSummary, morph: Float, phase: () -> Float,
    fraction: () -> Float, short: Boolean, landscape: Boolean, split: Boolean, scrollControls: Boolean,
    onMeasured: ((Int) -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val largeText = LocalDensity.current.fontScale > 1.25f
    Column(
        modifier = (if (scrollControls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .then(if (onMeasured == null) Modifier else Modifier.onSizeChanged { onMeasured(it.height) }),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TrackTitle(
            current.name,
            s.playing,
            Modifier.fillMaxWidth().testTag("stage-title"),
            style =
                (if (landscape || largeText) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
                    .copy(textAlign = TextAlign.Center, fontWeight = FontWeight.Black),
            maxLines = if (largeText) 3 else 2,
        )
        if (s.showPlayerTools && s.showPlayerCredits) Row(
            Modifier.fillMaxWidth().testTag("stage-artist"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Box(Modifier.weight(1f, fill = false)) {
                PlayerArtistLink(s, current, MaterialTheme.typography.bodySmall)
            }
            current.albumId?.let { albumId ->
                if (current.album.isNotBlank()) {
                    Box(Modifier.weight(1f, fill = false)) {
                        PlaybackCredit(current.album, Glyph.Cover, "查看专辑", current.sleeve) {
                            s.expansionTarget = 0f
                            s.openAlbum(CatalogEntry(albumId, current.album, current.coverUrl))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(if (short) 2.dp else 10.dp))
        Wave(fraction, morph, phase, Modifier.fillMaxWidth()) {
            s.seekMs((it * current.durationMs).toLong())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ElapsedTime(s)
            TimeLabel(current.seconds)
        }
        val neighbor = transportNeighbor(s)
        HintStrip {
            Row(
                Modifier.padding(top = if (short) 2.dp else 8.dp),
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
                    modifier = neighbor,
                    iconSize = 28.dp,
                )
                Transport(s.playing, morph, phase, 80.dp) {
                    s.togglePlayback()
                }
                Action(
                    Glyph.Next,
                    "下一首",
                    { s.skip(1) },
                    tone = ActionTone.Primary,
                    shape = RoundedCornerShape(10.dp, 28.dp, 28.dp, 10.dp),
                    size = 56.dp,
                    modifier = neighbor,
                    iconSize = 28.dp,
                )
            }
        }
        if (s.showPlayerTools) HintStrip {
            FlowRow(
                Modifier.padding(top = if (short) 2.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val liked = s.isLiked(current.id)
                if (PlayerTool.Favorite in s.playerTools) IconToggleButton(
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
                if (PlayerTool.Lyrics in s.playerTools) Action(if (s.lyrics) Glyph.Cover else Glyph.Lyrics,
                    if (s.lyrics) "返回封面" else if (split) "全屏歌词" else "切换歌词",
                    { s.lyrics = !s.lyrics }, ActionTone.Ghost, size = 48.dp)
                if (s.showPlayerTools && PlayerTool.Info in s.playerTools) Action(
                    Glyph.Info,
                    "音频信息",
                    { s.audioInfo = true },
                    tone = ActionTone.Ghost,
                    size = 48.dp,
                    iconSize = 26.dp,
                )
                if (s.showPlayerTools && PlayerTool.Comments in s.playerTools) Action(Glyph.Comment, "歌曲评论", { s.commentsTrack = current }, tone = ActionTone.Ghost, size = 48.dp)
                if (PlayerTool.Queue in s.playerTools) Action(
                    Glyph.Queue,
                    "待播队列",
                    { s.queue = true },
                    tone = ActionTone.Ghost,
                    size = 48.dp,
                    iconSize = 26.dp,
                )
                if (PlayerTool.Together in s.playerTools) s.together?.let { room ->
                    Action(Glyph.Together, "一起听", room::open, ActionTone.Ghost, size = 48.dp)
                }
                if (PlayerTool.Timer in s.playerTools) SleepTimerControl(s, short || landscape)
                if (PlayerTool.Volume in s.playerTools) VolumeControl(s, inDock = false)
                PlayerDisplayOptions(s)
            }
        }
    }
}

// Hidden views keep their last playhead. The audio engine and system media session
// continue following the live position, and the view reads it again on restore.
@Composable
internal fun rememberDisplayPosition(s: PlayerState): () -> Long {
    if (LocalVisualActivity.current) return remember(s) { s::positionMs }
    val frozen = remember(s) { Snapshot.withoutReadObservation { s.positionMs } }
    return { frozen }
}

@Composable
private fun ElapsedTime(s: PlayerState, inDock: Boolean = false) {
    val position = rememberDisplayPosition(s)
    val seconds by remember(position) { derivedStateOf { (position() / 1000).toInt() } }
    if (inDock) Label(timestamp(seconds), MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
    else TimeLabel(seconds)
}

@Composable
private fun MiniPlayer(
    s: PlayerState,
    morph: Float,
    phase: () -> Float,
    fraction: () -> Float,
    modifier: Modifier,
    showVolume: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Column(Modifier.weight(1f).testTag("dock-title")) {
            Label(
                s.track?.name.orEmpty(),
                MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
            Label(s.track?.artist.orEmpty(), MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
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
            48.dp,
        ) {
            s.togglePlayback()
        }
        Action(Glyph.Next, "下一首", { s.skip(1) }, tone = ActionTone.Ghost, size = 48.dp)
        if (showVolume) VolumeControl(s, inDock = true)
    }
}

@Composable
private fun FloatingPlayerDock(s: PlayerState, morph: Float, phase: () -> Float, fraction: () -> Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val song = s.track ?: return
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val roomy = maxWidth >= 760.dp
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (roomy) 8.dp else 2.dp),
        ) {
            if (roomy) DockTitle(s) else {
                Column(Modifier.weight(1f).padding(end = 6.dp).testTag("dock-title")) {
                    Label(song.name, MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val artistWidth = maxWidth * .42f
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.widthIn(max = artistWidth)) {
                                PlayerArtistLink(s, song, MaterialTheme.typography.bodySmall, inDock = true)
                            }
                            Wave(fraction = fraction,
                                morph = morph.coerceIn(0f, 1f), phase = phase, modifier = Modifier.weight(1f).testTag("dock-seek"),
                                remaining = cs.onSurfaceVariant.copy(alpha = .65f), amplitudeDp = 2.dp, strokeDp = 3.dp) {
                                s.seekMs((it * song.durationMs).toLong())
                            }
                        }
                    }
                }
            }
            val liked = s.isLiked(song.id)
            if (roomy) DockAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢这首歌", filled = liked) {
                scope.launch { s.favorite() }
            }
            if (roomy) ElapsedTime(s, inDock = true)
            if (roomy) Wave(
                fraction,
                morph.coerceIn(0f, 1f),
                phase,
                Modifier.weight(1.15f).testTag("dock-seek"),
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
            HintStrip {
                Row(horizontalArrangement = Arrangement.spacedBy(if (roomy) 8.dp else 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val neighbor = transportNeighbor(s)
                    if (roomy) DockAction(Glyph.Previous, "上一首", modifier = neighbor) { s.skip(-1) }
                    Transport(
                        s.playing,
                        morph.coerceIn(0f, 1f),
                        phase,
                        48.dp,
                        fill = cs.primary,
                        ink = cs.onPrimary,
                    ) {
                        s.togglePlayback()
                    }
                    DockAction(Glyph.Next, "下一首", modifier = neighbor) { s.skip(1) }
                    VolumeControl(s, inDock = true)
                    if (roomy) {
                        DockAction(Glyph.Queue, "待播队列") { s.queue = true }
                        DockAction(Glyph.Lyrics, "打开歌词") {
                            s.lyrics = true
                            s.expansionTarget = 1f
                        }
                    } else {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            DockAction(Glyph.Menu, "更多播放操作") { menu = true }
                            IeyMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("上一首") }, leadingIcon = { Symbol(Glyph.Previous) },
                                    onClick = { menu = false; s.skip(-1) })
                                DropdownMenuItem(text = { Text(if (liked) "取消喜欢" else "喜欢这首歌") },
                                    leadingIcon = { Symbol(Glyph.Heart, filled = liked) },
                                    onClick = { menu = false; scope.launch { s.favorite() } })
                                DropdownMenuItem(text = { Text("待播队列") }, leadingIcon = { Symbol(Glyph.Queue) },
                                    onClick = { menu = false; s.queue = true })
                                DropdownMenuItem(text = { Text("打开歌词") }, leadingIcon = { Symbol(Glyph.Lyrics) },
                                    onClick = { menu = false; s.lyrics = true; s.expansionTarget = 1f })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VolumeControl(s: PlayerState, inDock: Boolean) {
    var open by remember { mutableStateOf(false) }
    val slider = remember { FocusRequester() }
    val icon = if (s.volume == 0f) Glyph.Muted else Glyph.Volume
    val percent = "${(s.volume * 100).roundToInt()}%"
    Box {
        if (inDock) DockAction(icon, "调节音量") { open = true }
        else Action(icon, "调节音量", { open = true }, tone = ActionTone.Ghost, size = 48.dp, iconSize = 24.dp)
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(228.dp).onPreviewKeyEvent {
                if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                    open = false
                    true
                } else false
            },
            shape = RoundedCornerShape(20.dp),
        ) {
            LaunchedEffect(Unit) { slider.requestFocus() }
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label("音量", MaterialTheme.typography.titleSmall)
                Label(percent, MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), muted = true)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Action(icon, if (s.volume == 0f) "取消静音" else "静音", s::toggleMute,
                    tone = ActionTone.Ghost, size = 44.dp)
                Slider(
                    value = s.volume,
                    onValueChange = s::adjustVolume,
                    onValueChangeFinished = s::saveVolume,
                    modifier = Modifier.weight(1f).focusRequester(slider).semantics {
                        contentDescription = "播放音量"
                        stateDescription = percent
                    },
                )
            }
        }
    }
}

@Composable
private fun DockAction(icon: Glyph, label: String, filled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    ControlHint(label) {
        Box(
            modifier.size(48.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .clickable(role = Role.Button, onClick = click)
                .semantics { contentDescription = label },
            Alignment.Center,
        ) {
            Symbol(icon, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurface, filled)
        }
    }
}

@Composable
private fun RowScope.DockTitle(s: PlayerState) {
    Column(Modifier.weight(1f).testTag("dock-title")) {
        Label(
            s.track?.name.orEmpty(),
            MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 8.dp),
        )
        PlayerArtistLink(s, s.track, MaterialTheme.typography.bodySmall, inDock = true)
    }
}

@Composable
private fun PlayerDisplayOptions(s: PlayerState) {
    var open by remember { mutableStateOf(false) }
    Action(Glyph.Settings, "播放器显示选项", { open = true }, ActionTone.Ghost, size = 48.dp)
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("播放器显示") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsGroup("歌词") { LyricChoices(s) }
                SettingsGroup("布局") { PlayerLayoutChoices(s) }
            }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text("完成") } })
}

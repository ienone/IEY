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
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerInputScope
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
    preview: MutableState<Float?> = remember { mutableStateOf(null) },
    seek: ((Float) -> Unit)? = null,
) {
    if (seek == null) {
        WaveTrack(fraction, morph, phase, modifier.height(10.dp), accent, remaining, amplitudeDp, strokeDp, false)
        return
    }
    val interactions = remember { MutableInteractionSource() }
    val dragging by interactions.collectIsDraggedAsState()
    val waveScale by animateFloatAsState(if (dragging) 0f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    val colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = remaining)
    Slider(
        value = preview.value ?: fraction().coerceIn(0f, 1f),
        onValueChange = { preview.value = it },
        onValueChangeFinished = { preview.value?.let(seek); preview.value = null },
        interactionSource = interactions,
        colors = colors,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = "播放进度" },
        thumb = {
            Box(Modifier.size(14.dp, 48.dp), contentAlignment = Alignment.Center) {
                SliderDefaults.Thumb(interactions, colors = colors)
            }
        },
        track = { state ->
            WaveTrack({ state.value }, morph * waveScale.coerceIn(0f, 1f), phase,
                Modifier.fillMaxWidth().height(20.dp), accent, remaining, amplitudeDp, strokeDp, true)
        },
    )
}

@Composable
private fun WaveTrack(fraction: () -> Float, morph: Float, phase: () -> Float, modifier: Modifier,
    accent: Color, remaining: Color, amplitudeDp: Dp, strokeDp: Dp, gapForThumb: Boolean) {
    val wave = remember { Path() }
    Canvas(modifier) {
        val width = size.width
        val position = width * fraction().coerceIn(0f, 1f)
        val y = center.y
        val stroke = strokeDp.toPx()
        val gap = if (gapForThumb) 6.dp.toPx() + stroke / 2 else 0f
        val end = (position - gap).coerceAtLeast(0f)
        val remainingStart = position + gap
        if (remainingStart < width) {
            drawLine(remaining, Offset(remainingStart, y), Offset(width, y), stroke, StrokeCap.Round)
        }
        val amplitude = amplitudeDp.toPx() * morph
        if (end > 0f && amplitude < .01f) {
            drawLine(
                accent,
                Offset(0f, y),
                Offset(end, y),
                strokeDp.toPx(),
                StrokeCap.Round,
            )
        } else if (end > 0f) {
            wave.reset()
            val period = 3.8.dp.toPx()
            val angle = phase() * 2
            val step = (PI.toFloat() / 2) * period
            var x = 0f
            var height = y + sin(-angle) * amplitude
            var slope = cos(-angle) * amplitude / period
            wave.moveTo(0f, height)
            // Match the position and slope at both ends of each quarter-wave.
            while (x < end) {
                val next = minOf(x + step, end)
                val theta = next / period - angle
                val nextHeight = y + sin(theta) * amplitude
                val nextSlope = cos(theta) * amplitude / period
                val third = (next - x) / 3f
                wave.cubicTo(x + third, height + third * slope,
                    next - third, nextHeight - third * nextSlope, next, nextHeight)
                x = next
                height = nextHeight
                slope = nextSlope
            }
            drawPath(wave, accent, style = Stroke(strokeDp.toPx(), cap = StrokeCap.Round))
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
internal fun compactTabsHeight(fontScale: Float) = 64.dp + 20.dp * (fontScale - 1f).coerceAtLeast(0f)

internal class PlayerDockLayout(private val compact: Boolean, collapseProgress: Float, fontScale: Float = 1f) {
    val height = (if (compact) 56.dp else 74.dp) + 36.dp * (fontScale - 1f).coerceAtLeast(0f)
    private val tabsHeight = compactTabsHeight(fontScale)
    val tabsVisibleHeight = tabsHeight * (1f - collapseProgress)
    val bottom = if (compact) lerp(tabsHeight + 4.dp, 8.dp, collapseProgress) else 12.dp
    val sideInset = lerp(8.dp, 16.dp, collapseProgress)
    val corner = if (compact) lerp(16.dp, 28.dp, collapseProgress) else 32.dp

    fun width(viewport: Dp) = if (compact) viewport - sideInset * 2 else minOf(viewport - 24.dp, 1024.dp)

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
    else minOf(472.dp, width - 48.dp, height * .46f)
    ((cover.roundToPx() + 127) / 128).coerceAtLeast(1) * 128
}

@Composable
internal fun NowPlayingStage(
    s: PlayerState,
    t: IeyDensityTokens,
    palette: AmbientPalette,
    dock: PlayerDockLayout,
    transport: TransportMotion,
    progress: Float,
    onDrag: (Float) -> Unit,
    settle: (Float) -> Unit,
    coverPixels: Int,
    viewportWidth: Dp,
    viewportHeight: Dp,
    expandedWidth: Dp = viewportWidth,
    expandedHeight: Dp = viewportHeight,
    bottomInset: Dp = 0.dp,
    outerInsets: PaddingValues = PaddingValues(0.dp),
    warmup: PlayerWarmup? = null,
) {
    val cs = MaterialTheme.colorScheme
    val compact = t.size == SizeClass.Compact
    val w = viewportWidth
    val h = viewportHeight
    val dockW = dock.width(w)
    val dockH = dock.height
    val dockY = h - dockH - dock.bottom
    val p = progress.coerceIn(0f, 1f)
    val x = lerp((w - dockW) / 2, 0.dp, p)
    val y = lerp(dockY, 0.dp, p)
    val width = lerp(dockW, expandedWidth, p)
    val height = lerp(dockH, expandedHeight, p)
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val top = outerInsets.calculateTopPadding()
    val safeTop = (WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() - top).coerceAtLeast(0.dp)
    val bleedStart = outerInsets.calculateStartPadding(direction) * p
    val bleedEnd = outerInsets.calculateEndPadding(direction) * p
    val bleedTop = top * p
    val bleedBottom = outerInsets.calculateBottomPadding() * p
    val mobile = LocalMobileUi.current
    val spatial = MaterialTheme.motionScheme
    val morph = transport.morph
    val phase = transport.phase
    val shape = RoundedCornerShape(dock.corner * (1f - p))
    val dockColor =
        if (compact)
            selectionSurface(cs.surfaceContainerHigh, cs.primary)
        else cs.surfaceContainerHigh
    val travel = with(LocalDensity.current) { dockY.toPx().coerceAtLeast(1f) }
    val drag = rememberDraggableState { delta -> onDrag(-delta / travel) }
    val current = s.track ?: return
    val position = rememberDisplayPosition(s)
    val fraction = remember(position, current.durationMs) {
        { (position().toFloat() / current.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) }
    }

    // Extend only the backdrop under the cutout and system bars. The controls
    // keep the same safe bounds as the dock throughout the transition.
    StageSurface(s, palette, p, PaddingValues(bleedStart, bleedTop, bleedEnd, bleedBottom),
        Modifier.offset(x - bleedStart, y - bleedTop)
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .size(width + bleedStart + bleedEnd, height + bottomInset * p + bleedTop + bleedBottom)
            .testTag("player-surface")
            .semantics {
                if (p == 1f) dismiss { s.expansionTarget = 0f; true }
            }
            .shadow(if (compact) 0.dp else 12.dp * (1f - 4f * p).coerceAtLeast(0f), shape, clip = true)
            .background(androidx.compose.ui.graphics.lerp(dockColor, cs.surfaceContainerHighest, p))
            // Keep the vertical pointer node attached when the first drag removes page gestures.
            .draggable(drag, Orientation.Vertical, onDragStopped = { settle(-it / travel) })
            .then(if (mobile && p == 1f) Modifier.playerPages(s) else Modifier)
    ) {
        val landscape = expandedWidth >= 600.dp && expandedHeight <= 540.dp && expandedWidth >= expandedHeight * 1.35f
        val split = supportsSideLyrics() && !landscape && expandedWidth >= 780.dp &&
            (s.showSideLyrics || (!mobile && !s.showPlayerTools))
        val showFocusedLyrics = (mobile || !split) && s.lyrics
        val focus by animateFloatAsState(if (showFocusedLyrics) 1f else 0f,
            if (s.reduced) snap() else spatial.defaultSpatialSpec(), label = "歌词视图")
        val focusProgress = focus.coerceIn(0f, 1f)
        val short = expandedHeight < 660.dp
        // On short screens the secondary row would push playback off screen.
        // Its actions fit the same top menu used by the minimal player.
        val toolsBelow = mobile && s.showPlayerTools && expandedHeight >= (if (landscape) 350.dp else 500.dp)
        val fontScale = LocalDensity.current.fontScale
        // Keep the last measurement through resize and cover travel. A new key would
        // discard it even when the controls keep their size and emit no new callback.
        var measuredControls by remember { mutableIntStateOf(0) }
        val coverGap = if (short) 6.dp else 16.dp
        val estimate = (if (short) 263.dp else 298.dp) + 178.dp * (fontScale - 1f).coerceAtLeast(0f)
        val measured = with(LocalDensity.current) { measuredControls.toDp() }
        val controlBudget = when {
            measuredControls > 0 -> measured + coverGap
            mobile -> if (toolsBelow) estimate else estimate - 52.dp
            else -> estimate - (if (s.showPlayerTools && s.showPlayerCredits) 60.dp else 92.dp)
        }
        val desktopMargin = if (split) 40.dp else 64.dp
        val stageWidth = when {
            landscape -> minOf(expandedWidth - 48.dp, 1000.dp)
            split -> minOf(expandedWidth, 1240.dp)
            else -> expandedWidth
        }
        val gap = if (landscape) 28.dp else 64.dp
        val lane = when {
            landscape -> (stageWidth - gap) * .45f
            split -> (stageWidth - gap) / 2
            else -> expandedWidth
        }
        val stageLeft = (expandedWidth - stageWidth) / 2
        val mobileMargin = 48.dp
        val verticalReserve = if (mobile) safeTop + mobileMargin + 16.dp else desktopMargin * 2
        val artSize = if (landscape) minOf(lane, (expandedHeight - 84.dp).coerceAtLeast(48.dp), 414.dp) else
            minOf(lane - 48.dp, expandedHeight * .46f, (expandedHeight - controlBudget - verticalReserve).coerceAtLeast(if (mobile) 72.dp else 52.dp), if (split) 472.dp else 414.dp)
        val artTop = if (landscape) (expandedHeight - artSize) / 2 else
            ((expandedHeight + safeTop - artSize - controlBudget) / 2).coerceAtLeast(if (mobile) safeTop + mobileMargin else desktopMargin)
        val artLeft = stageLeft + (lane - artSize) / 2
        val start = if (compact) 40.dp else 52.dp
        // The stage, dock and sleeve share one progress so their screen offsets
        // add up to a straight path, including when the gesture reverses.
        val artTravel = p
        val sleeve = lerp(start, artSize, p)
        val sleeveTop = lerp((dockH - start) / 2, artTop, p)
        val sleeveLeft = lerp(if (compact) 14.dp else 19.dp, artLeft, p)
        val expandedAlpha = if (compact) ((p - .46f) / .23f).coerceIn(0f, 1f)
            else ((p - .54f) / .46f).coerceIn(0f, 1f)
        val focusLyrics = showFocusedLyrics && expandedAlpha > 0f
        warmup?.Prepare(s, p > 0f || s.expansionTarget > 0f, split,
            controls = { StageControls(s, current, morph, phase, fraction, short, landscape, false, toolsBelow, null) },
            tools = { PlayerTools(s, current, short) },
            backdrop = { AmbientFlowBackground(palette, s.dark, s.style, true, true, false) })
        // Prepare the controls during cover travel, before the lyrics enter. Keep the
        // invisible controls out of hit testing and accessibility until the fade begins.
        if (p > (if (compact) .38f else .28f) && (!mobile || focusProgress < 1f)) {
            if (expandedAlpha > 0f && !mobile) {
                val dragArea = LocalWindowDragArea.current
                dragArea?.invoke(Modifier.fillMaxWidth().height(56.dp))
            }
            val center = sleeveLeft + sleeve / 2
            val controlsWidth = if (landscape) minOf(stageWidth - lane - gap, 452.dp) else
                minOf(lane - 40.dp, maxOf(380.dp, artSize))
            val controlTop = sleeveTop + sleeve + coverGap
            val scrollControls = landscape || p >= .999f && (fontScale > 1.25f || expandedHeight < 500.dp ||
                controlBudget + artSize + verticalReserve > expandedHeight)
            val controlArea = if (landscape) {
                val controlsLeft = stageLeft + lane + gap + (stageWidth - lane - gap - controlsWidth) / 2
                Modifier.offset(x = controlsLeft * (width / expandedWidth)).width(controlsWidth * (width / expandedWidth))
                    .fillMaxHeight().padding(top = if (mobile) 48.dp else 64.dp, bottom = if (mobile) 12.dp else 64.dp)
            } else if (scrollControls) {
                // Scroll below the cover. Moving a tall control column upwards
                // would hide its title and seek bar behind the artwork.
                Modifier.offset(x = sleeveLeft + (sleeve - controlsWidth) / 2)
                    .width(controlsWidth).fillMaxHeight()
                    .padding(top = controlTop, bottom = (if (mobile) 8.dp else desktopMargin) + bottomInset)
            } else {
                // Measure the title, slider and buttons at their final width throughout
                // the flight. Only the layer moves and scales with the cover.
                val scale = minOf(((height - controlTop) / (controlBudget - 12.dp)).coerceIn(.42f, 1f),
                    minOf(center, width - center) * 2 / controlsWidth)
                Modifier.offset(center - controlsWidth / 2, controlTop)
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .width(controlsWidth)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(.5f, 0f)
                        scaleX = scale
                        scaleY = scale
                        alpha = expandedAlpha
                    }
            }
            Box(controlArea.revealControls(expandedAlpha, scrollControls).then(if (mobile) Modifier.graphicsLayer {
                alpha = 1f - focusProgress
                translationX = -size.width * .18f * focusProgress
            } else Modifier),
                contentAlignment = if (landscape) Alignment.Center else Alignment.TopCenter) {
                StageControls(s, current, morph.coerceIn(0f, 1f), phase, fraction, short, landscape, scrollControls, toolsBelow,
                    onMeasured = if (!landscape && (!scrollControls || p >= .999f)) { size -> measuredControls = size } else null)
            }
        }
        // Follow input in the layer. Only the release needs a spring.
        val offset = remember { mutableFloatStateOf(0f) }
        val coverInteractive = p == 1f && !focusLyrics && (s.showPlayerTools || !split)
        Box(
            Modifier.offset(sleeveLeft, sleeveTop)
                .size(sleeve)
                .graphicsLayer {
                    translationX = if (mobile) -size.width * .18f * focusProgress * expandedAlpha else offset.floatValue
                    alpha = 1f - focusProgress * expandedAlpha
                }
                .testTag("travel-sleeve")
                .then(
                    if (coverInteractive && (mobile || !split))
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
                .pointerInput(coverInteractive, s, s.reduced, spatial) {
                    if (coverInteractive && !mobile) swipeCover(s, offset, spatial.fastSpatialSpec())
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
                    drawCircle(cs.primary.copy(alpha = .32f), r - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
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
                lerp(if (mobile) 9.dp else 5.dp, if (mobile) 22.dp else 10.dp, artTravel),
                decodePixels = coverPixels,
                onPalette = { s.cacheTrackPalette(current.sleeve, it) },
            )
        }
        // Measure the side lyrics between mounting the transport and revealing
        // the toolbar. Their first text layout otherwise lands on the same frame.
        val prepareLyrics = split && p > .40f
        if (prepareLyrics || (expandedAlpha > 0f && (focusProgress > 0f || focusLyrics))) {
            // Lay out the lyrics at their destination size. Reflowing each line while the
            // dock grows also restarts the scroll that keeps the current lyric in focus.
            // A single-column desktop replaces just the sleeve. The transport stays put.
            val sideMargin = maxOf(64.dp, (expandedHeight * .075f).coerceAtMost(96.dp))
            // Full-screen phone lyrics have no toolbar. Mirror asymmetric system insets
            // so the active cue stays on the screen center, clear of the camera and bars.
            val fullLyrics = mobile && landscape
            val startInset = outerInsets.calculateStartPadding(direction)
            val endInset = outerInsets.calculateEndPadding(direction)
            val sideExtra = maxOf(startInset, endInset) - minOf(startInset, endInset)
            val insetTop = outerInsets.calculateTopPadding()
            val insetBottom = outerInsets.calculateBottomPadding() + bottomInset
            val verticalInset = maxOf(insetTop + safeTop, insetBottom)
            val top = when {
                fullLyrics -> verticalInset - insetTop
                split -> sideMargin
                mobile -> safeTop + mobileMargin
                else -> maxOf(64.dp, artTop)
            }
            val lyricWidth = when {
                fullLyrics -> minOf(expandedWidth - sideExtra - 24.dp, 568.dp).coerceAtLeast(0.dp)
                split -> lane
                mobile -> minOf(expandedWidth - 24.dp, 568.dp)
                else -> artSize
            }
            val bottom = when {
                fullLyrics -> expandedHeight - (verticalInset - insetBottom)
                split -> expandedHeight - sideMargin
                mobile -> expandedHeight - bottomInset - 16.dp
                else -> artTop + artSize
            }
            val lyricHeight = (bottom - top).coerceAtLeast(0.dp)
            val left = when {
                fullLyrics -> (expandedWidth - lyricWidth + endInset - startInset) / 2
                split -> lerp((expandedWidth + gap) / 2, (expandedWidth - lane) / 2, focusProgress)
                mobile -> (expandedWidth - lyricWidth) / 2
                else -> artLeft
            }
            val scale = minOf(width / expandedWidth, height / expandedHeight)
            val center = (left + lyricWidth / 2) * (width / expandedWidth)
            Box(Modifier.offset(center - lyricWidth * scale / 2, top * scale)
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .size(lyricWidth, lyricHeight)
                .revealControls(expandedAlpha, needsFadeLayer = false)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    if (mobile && !split) translationX = size.width * .18f * (1f - focusProgress)
                    alpha = expandedAlpha * if (split) 1f else focusProgress
                }, contentAlignment = Alignment.Center) {
                if (!mobile && !split) {
                    Column(Modifier.fillMaxSize()) {
                        Action(Glyph.Cover, "显示封面", { s.lyrics = false }, ActionTone.Ghost)
                        Box(Modifier.weight(1f)) { Lyrics(s, compact = true) }
                    }
                } else Lyrics(s, compact = !split, centerCue = split || fullLyrics)
            }
        }
        if (mobile && !focusLyrics && !toolsBelow && expandedAlpha > 0f) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = safeTop, end = 8.dp).width(48.dp).alpha(expandedAlpha)) {
                PlayerTools(s, current, short)
            }
        }
        if (!mobile && expandedAlpha > 0f) {
            // Keep secondary actions in the window chrome, outside the centred playback stack.
            val caption = studio.iey.navigation.LocalCaptionSize.current.width
            val available = (if (split) expandedWidth / 2 else expandedWidth - WindowControlsInset - 24.dp) - caption
            Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 16.dp + caption)
                .widthIn(max = available.coerceAtLeast(100.dp)).alpha(expandedAlpha)) {
                PlayerTools(s, current, short)
            }
        }
        val dockAlpha = if (compact) ((.38f - p) / .20f).coerceIn(0f, 1f) else (1f - p / .16f).coerceIn(0f, 1f)
        if (dockAlpha > 0f) {
            val swipe = remember(s) { MiniSwipe() }
            val release = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
            Box(Modifier.then(if (compact) Modifier.pointerInput(s) { swipe.track(this, s, release) } else Modifier)
                .offset(y = if (compact) sleeveTop + (sleeve - dockH) / 2 else 0.dp)
                .fillMaxWidth().height(dockH).alpha(dockAlpha)) {
                val controls =
                    Modifier.fillMaxSize()
                        .clickable(interactionSource = null, indication = null, onClickLabel = "展开播放器") { if (mobile) s.lyrics = !split; s.expansionTarget = 1f }
                        .padding(start = if (compact) sleeveLeft + sleeve + 12.dp else start + 31.dp, end = if (compact) 7.dp else 12.dp)
                if (compact) MiniPlayer(s, morph, phase, fraction, controls, dockW, swipe)
                else FloatingPlayerDock(s, morph, phase, fraction, controls)
                if (mobile) Box(Modifier.offset(x = sleeveLeft).width(sleeve).fillMaxHeight()
                    .clickable(interactionSource = null, indication = null, onClickLabel = "展开封面") {
                        s.lyrics = false
                        s.expansionTarget = 1f
                    })
            }
        }
    }
}

@Composable
private fun StageSurface(
    s: PlayerState,
    palette: AmbientPalette,
    p: Float,
    insets: PaddingValues,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier) {
        if (p > 0f) {
            AmbientFlowBackground(palette, s.dark, s.style, s.reduced, stage = true, playing = s.playing,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = p
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
        Box(Modifier.fillMaxSize().padding(insets), content = content)
    }
}

private fun Modifier.revealControls(opacity: Float, needsFadeLayer: Boolean): Modifier =
    when {
        opacity <= 0f -> clearAndSetSemantics { hideFromAccessibility() }.layout { child, constraints ->
            val body = child.measure(constraints)
            layout(body.width, body.height) {}
        }
        needsFadeLayer -> alpha(opacity)
        else -> this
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
    fraction: () -> Float, short: Boolean, landscape: Boolean, scrollControls: Boolean, toolsBelow: Boolean,
    onMeasured: ((Int) -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val largeText = LocalDensity.current.fontScale > 1.25f
    Column(
        modifier = (if (scrollControls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .then(if (onMeasured == null) Modifier else Modifier.onSizeChanged { onMeasured(it.height) }),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MarqueeGroup {
            TrackTitle(
                current.name,
                s.playing,
                Modifier.fillMaxWidth().testTag("stage-title"),
                style =
                    (if (landscape || largeText) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
                        .copy(textAlign = TextAlign.Center, fontWeight = FontWeight.Black),
                maxLines = if (largeText) 3 else 2, auto = true,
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
        }
        Spacer(Modifier.height(if (short) 2.dp else 10.dp))
        val preview = remember(current.id) { mutableStateOf<Float?>(null) }
        Wave(fraction, morph, phase, Modifier.fillMaxWidth(), preview = preview) {
            s.seekMs((it * current.durationMs).toLong())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ElapsedTime(s, preview)
            TimeLabel(current.seconds)
        }
        val neighbor = transportNeighbor(s)
        val previousPress = remember { MutableInteractionSource() }
        val nextPress = remember { MutableInteractionSource() }
        val left by previousPress.collectIsPressedAsState()
        val right by nextPress.collectIsPressedAsState()
        val push by animateFloatAsState(when { left -> 1f; right -> -1f; else -> 0f },
            MaterialTheme.motionScheme.fastSpatialSpec(), label = "播放控制联动")
        Box {
            Row(
                Modifier.padding(top = if (short) 2.dp else 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Action(
                    Glyph.Previous,
                    "上一首",
                    { s.skip(-1) },
                    tone = ActionTone.Tonal,
                    shape = ButtonGroupDefaults.connectedLeadingButtonShape,
                    size = 56.dp,
                    interaction = previousPress,
                    modifier = neighbor.graphicsLayer {
                        scaleX = 1f + .20f * push.coerceAtLeast(0f)
                        transformOrigin = TransformOrigin(0f, .5f)
                    },
                    iconSize = 28.dp,
                )
                Transport(s.playing, morph, phase, 80.dp, modifier = Modifier.graphicsLayer {
                    scaleX = 1f - .14f * abs(push)
                    translationX = 5.6.dp.toPx() * push
                }) {
                    s.togglePlayback()
                }
                Action(
                    Glyph.Next,
                    "下一首",
                    { s.skip(1) },
                    tone = ActionTone.Tonal,
                    shape = ButtonGroupDefaults.connectedTrailingButtonShape,
                    size = 56.dp,
                    interaction = nextPress,
                    modifier = neighbor.graphicsLayer {
                        scaleX = 1f + .20f * (-push).coerceAtLeast(0f)
                        transformOrigin = TransformOrigin(1f, .5f)
                    },
                    iconSize = 28.dp,
                )
            }
        }
        if (toolsBelow) PlayerTools(s, current, short)
    }
}

private class ToolAction(val icon: Glyph, val label: String, val click: () -> Unit)

@Composable
private fun PlayerTools(s: PlayerState, current: TrackSummary, short: Boolean) {
    val scope = rememberCoroutineScope()
    val mobile = LocalMobileUi.current
    var more by remember { mutableStateOf(false) }
    var quality by remember(current.id) { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var timer by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    val remaining = sleepTimerRemaining(s.sleepTimer)
    var editing by remember { mutableStateOf(false) }
    var timing by remember(current.id) { mutableStateOf(false) }
    val liked = s.isLiked(current.id)
    val id = current.id
    val hearts = if (!id.isDeviceSong && s.expansionTarget > 0f) rememberHearts(s, id) else null
    val comments = if (!id.isDeviceSong && s.expansionTarget > 0f) rememberCommentCount(s, id) else null
    val actions = buildMap {
        if (!current.id.isDeviceSong) put(PlayerTool.Favorite, ToolAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢这首歌") { scope.launch { s.favorite() } })
        put(PlayerTool.Queue, ToolAction(Glyph.Queue, "待播队列") { s.queue = true })
        if (!current.id.isDeviceSong) put(PlayerTool.Comments, ToolAction(Glyph.Comment, "歌曲评论") { s.commentsTrack = current })
        put(PlayerTool.Info, ToolAction(Glyph.Quality, "音质") { quality = true })
        s.together?.let { put(PlayerTool.Together, ToolAction(Glyph.Together, "一起听", it::open)) }
        put(PlayerTool.Timer, ToolAction(Glyph.Timer, remaining?.let { "定时停止播放，$it" } ?: "定时停止播放") { timer = true })
        put(PlayerTool.Volume, ToolAction(if (s.volume == 0f) Glyph.Muted else Glyph.Volume, "调节音量") { volume = true })
        put(PlayerTool.Settings, ToolAction(Glyph.Settings, "播放器显示选项") { options = true })
    }
    Box {
        BoxWithConstraints(if (mobile && s.showPlayerTools) Modifier.fillMaxWidth().padding(top = if (short) 2.dp else 12.dp) else Modifier,
            contentAlignment = Alignment.Center) {
            val pinned = s.playerTools.filter { it in actions }
            val slots = when {
                !s.showPlayerTools -> 0
                mobile -> ((maxWidth + 4.dp) / 52.dp).toInt() - 1
                else -> (maxWidth / 52.dp).toInt() - 2
            }.coerceAtLeast(0)
            val visible = pinned.take(slots)
            val levels = if (more || quality) rememberQualities(s, current.id) else null
            val overflow = pinned.drop(slots) + actions.keys.filterNot { it in pinned }
            val bar = if (mobile) Modifier else Modifier.background(
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .76f), RoundedCornerShape(50)
            )
            Row(bar, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                visible.forEach { tool -> key(tool) {
                    val item = actions.getValue(tool)
                    if (tool == PlayerTool.Favorite) {
                        SongMetric(item.icon, hearts, "喜欢这首歌", item.click, checked = liked, player = true)
                    } else if (tool == PlayerTool.Comments) {
                        SongMetric(item.icon, comments, item.label, item.click, player = true)
                    } else Box {
                        Action(item.icon, item.label, item.click, ActionTone.Ghost, size = 48.dp)
                        if (tool == PlayerTool.Info && quality && levels == null)
                            CircularProgressIndicator(Modifier.align(Alignment.BottomCenter).size(12.dp), strokeWidth = 2.dp)
                        if (tool == PlayerTool.Info && quality && levels != null) IeyMenu(true, { quality = false }, Modifier.width(SongMenuWidth)) {
                            AudioMenu(s, current, levels) { quality = false }
                        }
                        if (tool == PlayerTool.Settings && options) PlayerDisplayOptions(s, mobile) { options = false }
                        if (tool == PlayerTool.Timer && timer) SleepTimerOptions(s, mobile || short) { timer = false }
                        if (tool == PlayerTool.Volume && volume) VolumePopup(s) { volume = false }
                    }
                } }
                Box {
                    BadgedBox(badge = {
                        if (remaining != null && PlayerTool.Timer in overflow) Badge()
                    }) {
                        CompositionLocalProvider(LocalMenuOpen provides more) {
                            Action(Glyph.More, "更多播放操作", { more = true }, ActionTone.Ghost, size = 48.dp)
                        }
                    }
                    val child = quality && PlayerTool.Info !in visible
                    val page = if (child && levels != null) SongMenuPage.Quality else SongMenuPage.Actions
                    val back: (() -> Unit)? = if (child) ({ quality = false }) else null
                    SongMenuPopup(more, { more = false; quality = false }, back, page, s.reduced) { visiblePage ->
                        if (visiblePage == SongMenuPage.Quality) {
                            AudioMenu(s, current, levels.orEmpty()) { quality = false }
                            return@SongMenuPopup
                        }
                        overflow.forEach { tool ->
                            val item = actions.getValue(tool)
                            val count = when (tool) {
                                PlayerTool.Favorite -> hearts
                                PlayerTool.Comments -> comments
                                else -> null
                            }
                            IeyMenuItem(text = { Text(item.label) }, trailingIcon = count?.let { { MenuCount(it) } }, leadingIcon = {
                                if (tool == PlayerTool.Info && quality && levels == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                else Symbol(item.icon, filled = tool != PlayerTool.Favorite || liked)
                            }, onClick = { if (tool != PlayerTool.Info) { more = false; quality = false }; item.click() })
                        }
                        if (!s.verses?.lines.isNullOrEmpty()) {
                            IeyMenuItem(text = { Text("校准歌词") }, leadingIcon = { Symbol(Glyph.Lyrics) },
                                onClick = { more = false; timing = true })
                        }
                        if (overflow.isNotEmpty()) HorizontalDivider()
                        IeyMenuItem(text = { Text("编辑快捷按钮") }, leadingIcon = { Symbol(Glyph.Sort) },
                            onClick = { more = false; editing = true })
                    }
                    IeyMenu(timing, { timing = false }) {
                        val offset = s.lyricOffset
                        val value = when {
                            offset < 0 -> "提前 ${-offset} ms"
                            offset > 0 -> "延后 $offset ms"
                            else -> "原始时间"
                        }
                        Text(value, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                            style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            TextButton({ s.lyricOffset -= 200 }, enabled = offset > -15000) { Text("提前") }
                            TextButton({ s.lyricOffset = 0 }, enabled = offset != 0L) { Text("重置") }
                            TextButton({ s.lyricOffset += 200 }, enabled = offset < 15000) { Text("延后") }
                        }
                    }
                    if (options && PlayerTool.Settings !in visible) PlayerDisplayOptions(s, mobile) { options = false }
                    if (editing) PlayerToolEditor(s) { editing = false }
                    if (timer && PlayerTool.Timer !in visible) SleepTimerOptions(s, mobile || short) { timer = false }
                    if (volume && PlayerTool.Volume !in visible) VolumePopup(s) { volume = false }
                }
                if (!mobile) Action(Glyph.Down, "收起舞台", { s.expansionTarget = 0f },
                    ActionTone.Tonal, size = 48.dp)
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
private fun ElapsedTime(s: PlayerState, preview: State<Float?>, inDock: Boolean = false) {
    val position = rememberDisplayPosition(s)
    val duration = s.track?.durationMs ?: 0L
    val seconds by remember(position, preview, duration) { derivedStateOf {
        ((preview.value?.let { (it * duration).toLong() } ?: position()) / 1000).toInt()
    } }
    if (inDock) Label(timestamp(seconds), MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
    else TimeLabel(seconds)
}

private class MiniSwipe {
    var offset by mutableFloatStateOf(0f)
    var entering by mutableStateOf(false)

    suspend fun track(input: PointerInputScope, s: PlayerState, release: AnimationSpec<Float>) = with(input) {
        coroutineScope {
            val velocity = VelocityTracker()
            val threshold = 54.dp.toPx()
            val fling = 700.dp.toPx()
            var distance = 0f
            var version = 0
            var settling: Job? = null
            fun settle(commit: Boolean) {
                val direction = -distance.sign.toInt()
                if (commit && version == s.selectionVersion && s.canSwipeTrack(direction)) {
                    s.skip(direction)
                    entering = version != s.selectionVersion
                    if (entering) offset = direction * threshold
                }
                if (s.reduced) {
                    offset = 0f
                    entering = false
                } else settling = launch {
                    val start = offset
                    animate(start, 0f, animationSpec = release) { x, _ ->
                        offset = x.coerceIn(min(start, 0f), max(start, 0f))
                    }
                    entering = false
                }
            }
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    version = s.selectionVersion
                    var lastMove = down.uptimeMillis
                    velocity.resetTracking()
                    velocity.addPosition(down.uptimeMillis, down.position)
                    // Leave taps and predominantly vertical motion to the dock's expand gesture.
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: return@awaitEachGesture
                        if (!change.pressed || change.isConsumed || change.id != down.id) return@awaitEachGesture
                        lastMove = change.uptimeMillis
                        velocity.addPosition(lastMove, change.position)
                        val travel = change.position - down.position
                        if (travel.getDistance() < viewConfiguration.touchSlop) continue
                        if (abs(travel.x) <= abs(travel.y)) return@awaitEachGesture
                        settling?.cancel()
                        entering = false
                        change.consume()
                        distance = travel.x
                        break
                    }
                    fun follow() {
                        // Keep the hint in view even on a long pull.
                        val extra = (abs(distance) - threshold).coerceAtLeast(0f)
                        offset = if (!s.canSwipeTrack(-distance.sign.toInt())) 0f
                            else distance.sign * (min(abs(distance), threshold) + threshold * extra / (threshold + extra))
                    }
                    follow()
                    val released = horizontalDrag(down.id) { change ->
                        distance += change.positionChange().x
                        lastMove = change.uptimeMillis
                        velocity.addPosition(lastMove, change.position)
                        change.consume()
                        follow()
                    }
                    // A stationary up sample cancels the measured velocity of a short flick.
                    val up = currentEvent.changes.firstOrNull()
                    val speed = if (up != null && up.uptimeMillis - lastMove <= 80) velocity.calculateVelocity().x else 0f
                    settle(released && (abs(distance) >= threshold ||
                        (abs(distance) >= threshold / 3 && speed * distance.sign >= fling)))
                }
            } finally {
                offset = 0f
                entering = false
            }
        }
    }
}

@Composable
private fun MiniPlayer(
    s: PlayerState,
    morph: Float,
    phase: () -> Float,
    fraction: () -> Float,
    modifier: Modifier,
    dockWidth: Dp,
    swipe: MiniSwipe,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.weight(1f).clipToBounds(), contentAlignment = Alignment.CenterStart) {
            val hint by remember(swipe) { derivedStateOf { if (swipe.entering) 0 else -swipe.offset.sign.toInt() } }
            if (hint != 0) {
                Text(if (hint > 0) "下一首" else "上一首",
                    Modifier.align(if (hint > 0) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
                        .padding(horizontal = 6.dp).graphicsLayer {
                            translationX = hint * (size.width + 12.dp.toPx() - abs(swipe.offset)).coerceAtLeast(0f)
                            alpha = (abs(swipe.offset) / 54.dp.toPx()).coerceIn(0f, 1f)
                        }, style = MaterialTheme.typography.labelMedium, color = cs.primary, maxLines = 1)
            }
            Column(Modifier.fillMaxWidth().testTag("dock-title").graphicsLayer {
                translationX = swipe.offset
                alpha = if (swipe.entering) (1f - abs(swipe.offset) / 64.dp.toPx()).coerceIn(0f, 1f) else 1f
            }) {
                MarqueeGroup {
                    MovingLabel(s.track?.name.orEmpty(), MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    MovingLabel(s.track?.artist.orEmpty(), MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                Wave(
                    fraction,
                    morph.coerceIn(0f, 1f),
                    phase,
                    Modifier.fillMaxWidth().padding(end = 6.dp).testTag("mini-wave"),
                    accent = cs.primary,
                    remaining = cs.onSurfaceVariant.copy(alpha = .38f),
                    amplitudeDp = 1.5.dp,
                    strokeDp = 2.dp,
                )
            }
        }
        Transport(
            s.playing,
            morph.coerceIn(0f, 1f),
            phase,
            48.dp,
        ) {
            s.togglePlayback()
        }
        val showNext = dockWidth >= 424.dp
        if (showNext) Action(Glyph.Next, "下一首", { s.skip(1) }, tone = ActionTone.Ghost, size = 48.dp)
        if (dockWidth >= 482.dp) VolumeControl(s, inDock = true)
        s.track?.let { DockSongMenu(s, it, if (showNext) SongMenuOrigin.NarrowDock else SongMenuOrigin.CompactDock) }
    }
}

@Composable
private fun FloatingPlayerDock(s: PlayerState, morph: Float, phase: () -> Float, fraction: () -> Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val song = s.track ?: return
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val preview = remember(song.id) { mutableStateOf<Float?>(null) }
        val roomy = maxWidth >= 760.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (roomy) 8.dp else 2.dp),
        ) {
            if (roomy) DockTitle(s) else {
                Column(Modifier.weight(1f).padding(end = 6.dp).testTag("dock-title")) {
                    MarqueeGroup {
                        MovingLabel(song.name, MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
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
            }
            val liked = s.isLiked(song.id)
            if (roomy && !song.id.isDeviceSong) DockAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢这首歌", filled = liked) {
                scope.launch { s.favorite() }
            }
            if (roomy) ElapsedTime(s, preview, inDock = true)
            if (roomy) Wave(
                fraction,
                morph.coerceIn(0f, 1f),
                phase,
                Modifier.weight(1.15f).testTag("dock-seek"),
                accent = cs.primary,
                remaining = cs.onSurfaceVariant.copy(alpha = .65f),
                amplitudeDp = 2.5.dp, preview = preview,
            ) {
                s.seekMs((it * song.durationMs).toLong())
            }
            if (roomy)
                Label(
                    timestamp(song.seconds),
                    MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurface,
                )
            Box {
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
                    }
                    DockSongMenu(s, song, if (roomy) SongMenuOrigin.WideDock else SongMenuOrigin.NarrowDock)
                }
            }
        }
    }
}

@Composable
private fun DockSongMenu(s: PlayerState, song: TrackSummary, origin: SongMenuOrigin) {
    SongActions(s, song, origin = origin) { open ->
        DockAction(Glyph.More, "歌曲操作") { open() }
    }
}

@Composable
internal fun VolumeControl(s: PlayerState, inDock: Boolean) {
    var open by remember { mutableStateOf(false) }
    val icon = if (s.volume == 0f) Glyph.Muted else Glyph.Volume
    Box {
        if (inDock) DockAction(icon, "调节音量") { open = true }
        else Action(icon, "调节音量", { open = true }, tone = ActionTone.Ghost, size = 48.dp, iconSize = 24.dp)
        if (open) VolumePopup(s) { open = false }
    }
}

@Composable
private fun VolumePopup(s: PlayerState, close: () -> Unit) {
    val slider = remember { FocusRequester() }
    val icon = if (s.volume == 0f) Glyph.Muted else Glyph.Volume
    val percent = "${(s.volume * 100).roundToInt()}%"
    DropdownMenu(
        expanded = true,
        onDismissRequest = close,
        modifier = Modifier.width(228.dp).onPreviewKeyEvent {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                close()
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

@Composable
private fun DockAction(icon: Glyph, label: String, filled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    ControlHint(label) {
        QuietIconButton(onClick = click,
            modifier = modifier.size(48.dp).semantics { contentDescription = label }) {
            val colors = MaterialTheme.colorScheme
            Symbol(icon, Modifier.size(24.dp), if (icon == Glyph.Heart && filled) colors.tertiary else colors.onSurface, filled)
        }
    }
}

@Composable
private fun RowScope.DockTitle(s: PlayerState) {
    MarqueeGroup {
        Column(Modifier.weight(1f).testTag("dock-title")) {
            MovingLabel(s.track?.name.orEmpty(),
                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
            PlayerArtistLink(s, s.track, MaterialTheme.typography.bodySmall, inDock = true)
        }
    }
}

@Composable
private fun PlayerDisplayOptions(s: PlayerState, mobile: Boolean, close: () -> Unit) {
    DetailOptions("播放器显示", "完成", close) {
        LyricPreview(s)
        SegmentedSettings("歌词") { lyricChoices(s) }
        val wide = supportsSideLyrics()
        SegmentedSettings("布局") { playerLayoutChoices(s, wide, desktop = !mobile) }
    }
}

private fun Modifier.playerPages(s: PlayerState) = semantics {
    customActions = if (s.lyrics) listOf(CustomAccessibilityAction("查看封面") { s.lyrics = false; true })
    else listOf(CustomAccessibilityAction("查看歌词") { s.lyrics = true; true },
        CustomAccessibilityAction("待播队列") { s.queue = true; true })
}.pointerInput(s) {
    var distance = 0f
    detectHorizontalDragGestures(
        onDragStart = { distance = 0f },
        onDragEnd = {
            val threshold = minOf(size.width * .15f, 72.dp.toPx())
            when {
                distance < -threshold -> s.lyrics = true
                distance > threshold && s.lyrics -> s.lyrics = false
                distance > threshold -> s.queue = true
            }
        },
    ) { change, delta -> change.consume(); distance += delta }
}

private suspend fun PointerInputScope.swipeCover(
    s: PlayerState,
    position: MutableFloatState,
    release: AnimationSpec<Float>,
) = coroutineScope {
    var offset by position
    var returning: Job? = null
    var start = 0f
    fun settle() {
        if (s.reduced) offset = 0f
        else returning = launch {
            animate(offset, 0f, animationSpec = release) { x, _ -> offset = x }
        }
    }
    try {
        detectHorizontalDragGestures(
            onDragStart = {
                returning?.cancel()
                start = offset
            },
            onDragEnd = {
                val distance = offset - start
                if (abs(distance) > size.width * .14f) s.skip(if (distance < 0) 1 else -1)
                settle()
            },
            onDragCancel = { settle() },
        ) { change, delta ->
            change.consume()
            offset += delta
        }
    } finally { offset = 0f }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.graphics.shapes.Morph
import kotlin.math.*
import studio.iey.data.timestamp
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
    toggle: (() -> Unit)?,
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
    val face: @Composable () -> Unit = {
        Box(
            modifier
                .size(size)
                .alpha(if (enabled) 1f else .38f)
                .then(if (toggle == null) Modifier else Modifier.clickable(
                    enabled = enabled,
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onClick = toggle,
                ).semantics { contentDescription = description })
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
    if (toggle == null) face() else ControlHint(description, face)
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
    IeySlider(
        value = preview.value ?: fraction().coerceIn(0f, 1f),
        onValueChange = { preview.value = it },
        onValueChangeFinished = { preview.value?.let(seek); preview.value = null },
        interactionSource = interactions,
        colors = colors,
        modifier = modifier.heightIn(min = 48.dp).graphicsLayer().semantics { contentDescription = "播放进度" },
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
    // Record the moving track independently of the thumb, title and transport controls.
    val strokeStyle = with(LocalDensity.current) {
        val px = strokeDp.toPx()
        remember(px) { Stroke(px, cap = StrokeCap.Round) }
    }
    Canvas(modifier.graphicsLayer()) {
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
            var sine = sin(-angle)
            var cosine = cos(-angle)
            var height = y + sine * amplitude
            var slope = cosine * amplitude / period
            wave.moveTo(0f, height)
            // Match the position and slope at both ends of each quarter-wave.
            while (x < end) {
                val next = minOf(x + step, end)
                if (next == end) {
                    val theta = next / period - angle
                    sine = sin(theta)
                    cosine = cos(theta)
                } else {
                    val previous = sine
                    sine = cosine
                    cosine = -previous
                }
                val nextHeight = y + sine * amplitude
                val nextSlope = cosine * amplitude / period
                val third = (next - x) / 3f
                wave.cubicTo(x + third, height + third * slope,
                    next - third, nextHeight - third * nextSlope, next, nextHeight)
                x = next
                height = nextHeight
                slope = nextSlope
            }
            drawPath(wave, accent, style = strokeStyle)
        }

    }
}

// ExoPlayer briefly stops between media items. The pause action is already
// available during buffering. Keep the sleeve and controls in their playing
// shape, without changing the real playback clock or listening statistics.
internal val PlayerState.transportPlaying: Boolean
    get() = playing || (playbackError == null && audio.requestedPlayId?.let { it == track?.id } == true)

internal class TransportMotion(morph: State<Float>, phase: State<Float>) {
    val morph by morph
    val phase = { phase.value }
}

@Composable
internal fun rememberTransportMotion(s: PlayerState): TransportMotion {
    val morph =
        animateFloatAsState(
            if (s.transportPlaying) 1f else 0f,
            MaterialTheme.motionScheme.defaultSpatialSpec(),
        )
    val phase = rememberMotionPhase(s.track != null && s.transportPlaying && !s.settings.reduced)
    return remember(morph, phase) { TransportMotion(morph, phase) }
}

internal const val RemainingTrackAlpha = .64f

// The two rows fade independently. Leave a measured slot in each and draw just
// one key above them, following the gesture even if it reverses between rows.
internal class TransportFlight {
    private var start by mutableStateOf(Offset.Zero)
    private var end by mutableStateOf(Offset.Zero)
    private var origin by mutableStateOf(Offset.Zero)
    private var endWidth by mutableFloatStateOf(0f)

    val dock = Modifier.size(48.dp).onPlaced { start = it.localToRoot(it.size.toSize().center) }
    val stage = Modifier.onPlaced {
        end = it.localToRoot(it.size.toSize().center)
        endWidth = (it.localToRoot(Offset(it.size.width.toFloat(), 0f)) - it.localToRoot(Offset.Zero)).getDistance()
    }

    fun travel(from: Float, to: Float, progress: Float) = Modifier.size(48.dp)
        .onPlaced { origin = it.localToRoot(it.size.toSize().center) }
        .graphicsLayer {
            val shift = (start - origin) * from + (end - origin) * to
            translationX = shift.x
            translationY = shift.y
            val scale = 1f + progress * .55f * (1f - from - to) + (endWidth / size.width - 1f) * to
            scaleX = scale
            scaleY = scale
        }
}

@Composable
internal fun transportNeighbor(s: PlayerState): Modifier {
    val squeeze = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(s.transportPlaying) }
    LaunchedEffect(s.transportPlaying, s.settings.reduced) {
        val changed = previous != s.transportPlaying
        previous = s.transportPlaying
        if (changed && !s.settings.reduced) {
            squeeze.animateTo(.9f, tween(65))
            squeeze.animateTo(1f, spring(dampingRatio = .68f, stiffness = 550f))
        } else squeeze.snapTo(1f)
    }
    return Modifier.graphicsLayer { scaleX = squeeze.value; scaleY = 1f + (1f - scaleX) * .35f }
}

// Hidden views keep their last playhead. The audio engine and system media session
// continue following the live position, and the view reads it again on restore.
@Composable
internal fun rememberDisplayPosition(s: PlayerState): () -> Long {
    if (LocalVisualActivity.current) return remember(s) { s::positionMs }
    val frozen = remember(s) { Snapshot.withoutReadObservation { s.positionMs } }
    return { frozen }
}

// A decoder update between two wave ticks would submit an extra frame for
// the thumb. Sample it on the same tick instead. Drag previews still read
// directly from the input, and a paused or reduced-motion slider has no clock.
@Composable
internal fun rememberTrackPosition(s: PlayerState, song: ULong): () -> Long {
    val clock = LocalMotionClock.current
    if (clock == null || !LocalVisualActivity.current || !s.playing || s.settings.reduced)
        return rememberDisplayPosition(s)
    val sample = remember(s, song) { mutableLongStateOf(Snapshot.withoutReadObservation { s.positionMs }) }
    DisposableEffect(clock, sample) {
        val remove = clock.subscribe { sample.longValue = s.positionMs }
        onDispose { remove() }
    }
    return remember(sample) { { sample.longValue } }
}

@Composable
internal fun ElapsedTime(s: PlayerState, preview: State<Float?>, inDock: Boolean = false) {
    val position = rememberDisplayPosition(s)
    val duration = s.track?.durationMs ?: 0L
    val seconds by remember(position, preview, duration) { derivedStateOf {
        ((preview.value?.let { (it * duration).toLong() } ?: position()) / 1000).toInt()
    } }
    if (inDock) Label(timestamp(seconds), MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
    else TimeLabel(seconds)
}

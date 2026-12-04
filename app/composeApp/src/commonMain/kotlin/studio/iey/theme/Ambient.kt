@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.palettes.TonalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// Same uniform layout and fragment program on Skia and Android.
internal const val mesh =
    """
uniform float2 viewport;
uniform float time;
uniform float3 c0; uniform float3 c1; uniform float3 c2; uniform float3 c3;
half4 main(float2 xy) {
    float2 uv = xy / viewport;
    float2 q = uv + 0.12 * sin(uv.yx * 4.1 + float2(time, -time * 0.72));
    float a = smoothstep(-0.12, 1.03, q.x + 0.15 * sin(q.y * 5.1 - time));
    float b = smoothstep(0.04, 1.1, q.y + 0.20 * sin(q.x * 4.6 + time));
    float3 col = mix(mix(c3,c2,a),mix(c0,c1,a),b);
    float halo = 1.0 - smoothstep(0.05, 0.64, length((q - float2(0.63,0.31)) * float2(1.1,0.84)));
    col = mix(col, c0, 0.21 * halo);
    float noise = fract(52.9829189 * fract(dot(xy, float2(0.06711056,0.00583715)))) - 0.5;
    return half4(col + noise / 255.0, 1);
}
"""

// The shader still blends four corners. Keep the artwork hues, with a quieter neutral
// corner and different tones even when Score returns only one color.
internal fun tones(p: AmbientPalette, dark: Boolean, style: PaletteStyle = PaletteStyle.Cmf): List<Color> {
    val roles = p.resolve(dark, style).roles
    val third = if (style == PaletteStyle.Cmf) p.third?.let { TonalPalette.fromInt(it.toArgb()) } ?: roles.primaryPalette
        else roles.secondaryPalette
    return listOf(
        Color(roles.primaryPalette.tone(if (dark) 20 else 92)),
        Color(roles.tertiaryPalette.tone(if (dark) 19 else 91)),
        Color(third.tone(if (dark) 12 else 96)),
        Color(roles.neutralPalette.tone(if (dark) 5 else 99)),
    )
}

internal val LocalVisualActivity = compositionLocalOf { true }

internal class WindowMotionClock(private val scope: CoroutineScope) {
    private val listeners = mutableSetOf<(Long) -> Unit>()
    private var job: Job? = null

    fun subscribe(listener: (Long) -> Unit): () -> Unit {
        listeners.add(listener)
        if (job == null) job = scope.launch {
            while (isActive) {
                delay(28)
                withFrameNanos { now -> listeners.forEach { it(now) } }
            }
        }
        return {
            listeners.remove(listener)
            if (listeners.isEmpty()) {
                job?.cancel()
                job = null
            }
        }
    }
}

internal val LocalMotionClock = staticCompositionLocalOf<WindowMotionClock?> { null }

@Composable
internal fun rememberWindowMotionClock(): WindowMotionClock {
    val scope = rememberCoroutineScope()
    return remember(scope) { WindowMotionClock(scope) }
}

// Wake every visible decoration on the same display frame. A window with no
// subscribers requests no decorative frames.
// Input, scroll and transition springs continue to use the platform frame clock.
@Composable
internal fun rememberMotionPhase(active: Boolean, initial: Float = 0f, speed: () -> Float = { 1f }): State<Float> {
    val phase = remember { mutableFloatStateOf(initial) }
    val rate by rememberUpdatedState(speed)
    val running = active && LocalVisualActivity.current
    val clock = LocalMotionClock.current ?: rememberWindowMotionClock()
    DisposableEffect(clock, running) {
        var previous = 0L
        val remove = if (!running) null else clock.subscribe { now ->
            if (previous != 0L) phase.floatValue += ((now - previous) / 1e9f).coerceIn(0f, .1f) * rate()
            previous = now
        }
        onDispose { remove?.invoke() }
    }
    return phase
}

@Composable
fun AmbientFlowBackground(
    palette: AmbientPalette,
    isDark: Boolean,
    style: BackgroundStyle,
    reducedMotion: Boolean,
    stage: Boolean,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    if (style == BackgroundStyle.PureTheme || style == BackgroundStyle.PlayerStageOnly && !stage) {
        val colors = MaterialTheme.colorScheme
        Box(modifier.background(if (stage) colors.surface else colors.surfaceContainerLow))
        return
    }
    val velocity by
        animateFloatAsState(
            if (playing && !reducedMotion) .17f else 0f,
            MaterialTheme.motionScheme.slowEffectsSpec(),
        )
    val phase = rememberMotionPhase(velocity > .0001f && !reducedMotion, initial = .6f) { velocity }
    val variant = LocalPaletteStyle.current
    val stops = remember(palette, isDark, variant) { tones(palette, isDark, variant) }
    val colors = key(isDark) {
        stops.map { animateColorAsState(it, MaterialTheme.motionScheme.slowEffectsSpec()).value }
    }
    FlowCanvas(colors, { phase.value }, modifier)
}

@Composable
internal expect fun FlowCanvas(colors: List<Color>, time: () -> Float, modifier: Modifier)

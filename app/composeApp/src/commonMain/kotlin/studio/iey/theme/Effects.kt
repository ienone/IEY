package studio.iey.theme

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*

// The same separable kernel runs as SkSL on Skiko and AGSL on Android.
// A zero radius returns the original pixel. Clamping keeps transparent edges out of the filter.
internal const val coverKernel =
    """
uniform shader artwork;
uniform float2 viewport;
uniform float2 axis;
half4 main(float2 p) {
    float t = smoothstep(0.60, 1.0, p.y / viewport.y);
    if (t <= 0.0) return artwork.eval(p);
    float2 stepSize = axis * t;
    half4 c = artwork.eval(p) * 0.227027;
    for (int i = 1; i <= 4; ++i) {
        float w = i == 1 ? 0.194595 : (i == 2 ? 0.121622 : (i == 3 ? 0.054054 : 0.016216));
        float2 d = stepSize * float(i);
        c += (artwork.eval(clamp(p-d, float2(0.5), viewport-0.5)) +
              artwork.eval(clamp(p+d, float2(0.5), viewport-0.5))) * w;
    }
    return c;
}
"""

internal expect fun coverBlurEffect(size: IntSize, step: Float): RenderEffect?

internal fun Modifier.progressiveBottomBlur(palette: AmbientPalette): Modifier = composed {
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    val step = with(LocalDensity.current) { 3.5.dp.toPx() }
    val blur =
        remember(pixels, step) {
            if (pixels.width > 0 && pixels.height > 0) coverBlurEffect(pixels, step) else null
        }
    val ink = lerp(Color.Black, palette.c0, .12f)
    val strength = .76f + .16f * palette.colors.maxOf { it.luminance() }
    this.onSizeChanged { pixels = it }
        .drawWithCache {
            val mist =
                Brush.verticalGradient(
                    .0f to Color.Transparent,
                    .60f to ink.copy(alpha = 0f),
                    .63f to ink.copy(alpha = strength * .23f),
                    .69f to ink.copy(alpha = strength * .72f),
                    .87f to ink.copy(alpha = strength * .95f),
                    1f to ink.copy(alpha = strength),
                )
            onDrawWithContent {
                drawContent()
                drawRect(mist)
            }
        }
        .graphicsLayer { renderEffect = blur }
}

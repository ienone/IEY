package studio.iey.theme

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*

internal enum class ArtworkFade(val horizontal: Boolean, val clearAt: Float, val softAt: Float, val radius: Dp) {
    Caption(false, .26f, 1f, 12.dp),
    PortraitLeft(true, .36f, .015f, 8.dp),
    PortraitBottom(false, .42f, .94f, 12.dp);

    fun slope(size: IntSize): Float {
        val length = if (horizontal) size.width else size.height
        return 1f / (length * (softAt - clearAt))
    }

    val intercept get() = -clearAt / (softAt - clearAt)
}

// Both passes use the same spatial radius. Adjacent Gaussian taps share a bilinear
// sample, keeping dense textures from echoing as the sampling radius grows.
internal const val coverKernel = """
uniform shader artwork;
uniform float2 viewport;
uniform float3 ramp;
uniform float2 axis;
uniform float maxRadius;
half4 main(float2 p) {
    float t = smoothstep(0.0, 1.0, dot(p, ramp.xy) + ramp.z);
    float radius = t * maxRadius;
    half4 center = artwork.eval(p);
    if (radius < 0.5) return center;
    float sigma = radius * 0.43;
    float exponent = -0.5 / (sigma * sigma);
    float4 sum = float4(center);
    float total = 1.0;
    for (int tap = 1; tap <= 48; tap += 2) {
        float i = float(tap);
        if (i > radius + 1.0) break;
        float j = i + 1.0;
        float a = exp(i*i*exponent) * clamp(radius-i+1.0, 0.0, 1.0);
        float b = exp(j*j*exponent) * clamp(radius-j+1.0, 0.0, 1.0);
        float weight = a+b;
        float2 d = axis * (i+b/max(weight, 0.000001));
        sum += weight * (artwork.eval(clamp(p-d, float2(0.5), viewport-0.5))
                       + artwork.eval(clamp(p+d, float2(0.5), viewport-0.5)));
        total += 2.0*weight;
    }
    return half4(sum / total);
}
"""

internal expect fun coverBlurEffect(size: IntSize, fade: ArtworkFade, radiusPx: Float): RenderEffect?

internal fun Modifier.progressiveBottomBlur(palette: AmbientPalette): Modifier {
    val light = palette.colors.maxOf { it.luminance() }
    val shade = lerp(Color.Black, palette.c0, .14f).copy(alpha = .69f + .16f * light)
    return artworkFade(ArtworkFade.Caption, shade)
}

internal fun Modifier.artworkFade(
    fade: ArtworkFade,
    tint: Color,
    referenceSize: DpSize? = null,
): Modifier = composed {
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val reference = referenceSize?.let { with(density) { IntSize(it.width.roundToPx(), it.height.roundToPx()) } }
    val pixels = reference ?: measured
    val radius = with(density) { fade.radius.toPx().coerceAtMost(48f) }
    val blur = remember(pixels, fade, radius) {
        if (pixels.width > 0 && pixels.height > 0) coverBlurEffect(pixels, fade, radius) else null
    }
    this.then(if (reference == null) Modifier.onSizeChanged { measured = it } else Modifier).clipToBounds()
        .drawWithCache {
            // Match the blur envelope, including its zero slope at the sharp and solid ends.
            val stops = Array(13) { i ->
                val t = i / 12f
                val eased = t * t * (3f - 2f * t)
                val fraction = fade.clearAt + (fade.softAt - fade.clearAt) * t
                fraction to tint.copy(alpha = tint.alpha * eased)
            }.let { if (fade.clearAt < fade.softAt) it else it.reversedArray() }
            val scrim = if (fade.horizontal) {
                Brush.horizontalGradient(*stops)
            } else {
                Brush.verticalGradient(*stops)
            }
            onDrawWithContent {
                drawContent()
                drawRect(scrim)
            }
        }
        .graphicsLayer { renderEffect = blur }
}

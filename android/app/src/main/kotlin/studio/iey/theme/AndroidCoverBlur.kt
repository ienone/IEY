package studio.iey.theme

import studio.iey.feature.ease
import android.graphics.RenderEffect as AndroidEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

internal fun coverBlurEffect(size: IntSize, fade: ArtworkFade, radiusPx: Float, sourceLeftPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < 33) return null
    if (!fade.horizontal) {
        // The caller already resolved and capped the radius in pixels. Use the full portrait
        // as the gradient reference as it collapses, so the final avatar stays sharp.
        val stops = List(5) { index ->
            val t = index / 4f
            BlurStop(fade.clearAt + t * (fade.softAt - fade.clearAt), (radiusPx * t.ease()).dp)
        }
        return BlurRadiusSpec.verticalGradient(stops).createRenderEffect(size.toSize(), Density(1f))
    }
    // The wide header extends sampling past the actual left edge of the photo, inside
    // a wider layer. A standard edge treatment would clamp to the transparent margin.
    fun pass(x: Float, y: Float): AndroidEffect {
        val shader = RuntimeShader(coverKernel)
        shader.setFloatUniform("viewport", size.width.toFloat(), size.height.toFloat())
        val slope = fade.slope(size)
        shader.setFloatUniform("ramp", slope, 0f, fade.intercept)
        shader.setFloatUniform("maxRadius", radiusPx)
        shader.setFloatUniform("sourceLeft", if (x == 1f) sourceLeftPx else 0f)
        shader.setFloatUniform("axis", x, y)
        return AndroidEffect.createRuntimeShaderEffect(shader, "artwork")
    }
    return AndroidEffect.createChainEffect(pass(0f, 1f), pass(1f, 0f)).asComposeRenderEffect()
}

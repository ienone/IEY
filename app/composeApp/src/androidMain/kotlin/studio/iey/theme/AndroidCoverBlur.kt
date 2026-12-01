package studio.iey.theme

import android.graphics.RenderEffect as AndroidEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize

internal actual fun coverBlurEffect(size: IntSize, fade: ArtworkFade, radiusPx: Float, sourceLeftPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < 33) return null
    fun pass(x: Float, y: Float): AndroidEffect {
        val shader = RuntimeShader(coverKernel)
        shader.setFloatUniform("viewport", size.width.toFloat(), size.height.toFloat())
        val slope = fade.slope(size)
        shader.setFloatUniform("ramp", if (fade.horizontal) slope else 0f, if (fade.horizontal) 0f else slope, fade.intercept)
        shader.setFloatUniform("maxRadius", radiusPx)
        shader.setFloatUniform("sourceLeft", if (x == 1f) sourceLeftPx else 0f)
        shader.setFloatUniform("axis", x, y)
        return AndroidEffect.createRuntimeShaderEffect(shader, "artwork")
    }
    return AndroidEffect.createChainEffect(pass(0f, 1f), pass(1f, 0f)).asComposeRenderEffect()
}

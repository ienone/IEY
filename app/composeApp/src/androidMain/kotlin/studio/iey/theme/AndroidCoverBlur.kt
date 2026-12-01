package studio.iey.theme

import android.graphics.RenderEffect as AndroidEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize

internal actual fun coverBlurEffect(size: IntSize, step: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < 33) return null
    fun pass(x: Float, y: Float): AndroidEffect {
        val shader = RuntimeShader(coverKernel)
        shader.setFloatUniform("viewport", size.width.toFloat(), size.height.toFloat())
        shader.setFloatUniform("axis", x, y)
        return AndroidEffect.createRuntimeShaderEffect(shader, "artwork")
    }
    return AndroidEffect.createChainEffect(pass(0f, step), pass(step, 0f)).asComposeRenderEffect()
}

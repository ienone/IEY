package studio.iey.theme

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private val coverProgram by lazy { RuntimeEffect.makeForShader(coverKernel) }

internal actual fun coverBlurEffect(size: IntSize, step: Float): RenderEffect? =
    RuntimeShaderBuilder(coverProgram).use { shader ->
        shader.uniform("viewport", size.width.toFloat(), size.height.toFloat())
        shader.uniform("axis", step, 0f)
        ImageFilter.makeRuntimeShader(shader, "artwork", null).use { horizontal ->
            shader.uniform("axis", 0f, step)
            ImageFilter.makeRuntimeShader(shader, "artwork", horizontal).asComposeRenderEffect()
        }
    }

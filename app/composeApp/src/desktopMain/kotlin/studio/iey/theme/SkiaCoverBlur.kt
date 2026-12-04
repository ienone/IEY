package studio.iey.theme

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

// Compose 1.13 still maps progressive gradients to a zero-radius filter on Skiko (CMP-10799).
private val coverProgram by lazy { RuntimeEffect.makeForShader(coverKernel) }

internal actual fun coverBlurEffect(size: IntSize, fade: ArtworkFade, radiusPx: Float, sourceLeftPx: Float): RenderEffect? =
    coverImageFilter(size, fade, radiusPx, sourceLeftPx).asComposeRenderEffect()

internal fun coverImageFilter(size: IntSize, fade: ArtworkFade, radiusPx: Float, sourceLeftPx: Float): ImageFilter =
    RuntimeShaderBuilder(coverProgram).use { shader ->
        shader.uniform("viewport", size.width.toFloat(), size.height.toFloat())
        val slope = fade.slope(size)
        shader.uniform("ramp", if (fade.horizontal) slope else 0f, if (fade.horizontal) 0f else slope, fade.intercept)
        shader.uniform("maxRadius", radiusPx)
        shader.uniform("sourceLeft", sourceLeftPx)
        shader.uniform("axis", 1f, 0f)
        ImageFilter.makeRuntimeShader(shader, "artwork", null).use { horizontal ->
            shader.uniform("sourceLeft", 0f)
            shader.uniform("axis", 0f, 1f)
            ImageFilter.makeRuntimeShader(shader, "artwork", horizontal)
        }
    }

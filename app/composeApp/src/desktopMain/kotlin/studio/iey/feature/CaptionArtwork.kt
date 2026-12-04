package studio.iey.feature

import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import coil3.size.Dimension
import coil3.size.Size
import coil3.transform.Transformation
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import studio.iey.theme.ArtworkFade
import studio.iey.theme.coverImageFilter

internal actual fun captionArtworkTransformation(radius: Float, sample: (suspend (Painter) -> Unit)?): Transformation? =
    object : Transformation() {
        override val cacheKey = "iey-caption-v2-$radius"

        override suspend fun transform(input: Bitmap, size: Size): Bitmap {
            val width = (size.width as? Dimension.Pixels)?.px ?: input.width
            val height = (size.height as? Dimension.Pixels)?.px ?: input.height
            sample?.invoke(BitmapPainter(input.asComposeImageBitmap()))
            val scale = maxOf(width.toFloat() / input.width, height.toFloat() / input.height)
            val cropWidth = width / scale
            val cropHeight = height / scale
            val crop = Rect.makeXYWH((input.width - cropWidth) / 2, (input.height - cropHeight) / 2, cropWidth, cropHeight)
            val result = Bitmap()
            try {
                check(result.allocN32Pixels(width, height))
                Canvas(result).use { canvas ->
                    Image.makeFromBitmap(input).use { image ->
                        if (radius < 18f) drawBlurredCover(canvas, image, crop, width, height, radius)
                        else drawRetinaCover(canvas, image, crop, width, height, radius)
                    }
                }
                return result.setImmutable()
            } catch (e: Throwable) {
                result.close()
                throw e
            }
        }
    }

private fun drawBlurredCover(canvas: Canvas, image: Image, crop: Rect, width: Int, height: Int, radius: Float) {
    coverImageFilter(IntSize(width, height), ArtworkFade.Caption, radius, 0f).use { filter ->
        Paint().use { paint ->
            paint.imageFilter = filter
            canvas.drawImageRect(image, crop, Rect.makeWH(width.toFloat(), height.toFloat()), SamplingMode.LINEAR, paint, true)
        }
    }
}

// Only the soft part needs filtering. Keep the original pixels where the radius is
// small, then blend in the half-resolution filter as the blur exceeds a physical pixel.
private val captionBlend by lazy {
    RuntimeEffect.makeForShader("""
        uniform shader original;
        uniform shader softened;
        uniform float4 crop;
        uniform float2 viewport;
        uniform float2 softSize;
        uniform float2 blendBand;
        half4 main(float2 p) {
            float2 uv = p / viewport;
            if (uv.y >= blendBand.y) return softened.eval(uv * softSize);
            half4 sharp = original.eval(crop.xy + uv * crop.zw);
            if (uv.y <= blendBand.x) return sharp;
            return mix(sharp, softened.eval(uv * softSize), smoothstep(blendBand.x, blendBand.y, uv.y));
        }
    """.trimIndent())
}

private fun drawRetinaCover(canvas: Canvas, image: Image, crop: Rect, width: Int, height: Int, radius: Float) {
    val softWidth = (width + 1) / 2
    val softHeight = (height + 1) / 2
    val fade = ArtworkFade.Caption
    Surface.makeRasterN32Premul(softWidth, softHeight).use { surface ->
        drawBlurredCover(surface.canvas, image, crop, softWidth, softHeight, radius / 2)
        surface.makeImageSnapshot().use { soft ->
            RuntimeShaderBuilder(captionBlend).use { builder ->
                image.makeShader(sampling = SamplingMode.LINEAR).use { builder.child("original", it) }
                soft.makeShader(sampling = SamplingMode.LINEAR).use { builder.child("softened", it) }
                builder.uniform("crop", crop.left, crop.top, crop.width, crop.height)
                builder.uniform("viewport", width.toFloat(), height.toFloat())
                builder.uniform("softSize", softWidth.toFloat(), softHeight.toFloat())
                builder.uniform("blendBand", fade.clearAt, fade.clearAt + (fade.softAt - fade.clearAt) * .22f)
                builder.makeShader().use { shader ->
                    Paint().use { paint ->
                        paint.shader = shader
                        canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), paint)
                    }
                }
            }
        }
    }
}

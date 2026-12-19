package studio.iey.feature

import coil3.Image
import coil3.ImageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.transformations
import coil3.size.Dimension
import coil3.size.Precision
import okio.ByteString.Companion.decodeHex
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

// A decoded Bitmap can outlive its eviction from Coil until the JVM collects
// its small wrapper. Keep the JPEG in Coil and let Skia own the pixel cache.
private class EncodedCover(private val image: SkiaImage, override val size: Long) : Image {
    override val width = image.width
    override val height = image.height
    override val shareable = true
    private val bounds = Rect.makeWH(width.toFloat(), height.toFloat())

    override fun draw(canvas: Canvas) {
        canvas.drawImageRect(image, bounds, bounds, SamplingMode.LINEAR, null, true)
    }
}

internal object CoverDecoder : Decoder.Factory {
    private val jpegSignature = "ffd8ff".decodeHex()

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        if (options.extras[NetEaseCoverThumbnail.enabled] != true || options.transformations.isNotEmpty()) return null
        val width = (options.size.width as? Dimension.Pixels)?.px ?: return null
        val height = (options.size.height as? Dimension.Pixels)?.px ?: return null
        // CDN sizes are rounded up by at most 1.5x. Downsample originals
        // returned by the CDN on Coil's worker instead of on the render thread.
        val maxSide = minOf(1024, maxOf(width, height) * 3 / 2)
        return Decoder {
            val source = result.source.source()
            if (!source.rangeEquals(0, jpegSignature)) return@Decoder null
            // Leave the source intact for Coil's decoder on every fallback path.
            if (source.request(1024L * 1024)) return@Decoder null
            val bytes = source.peek().readByteArray()
            val image = SkiaImage.makeFromEncoded(bytes)
            val needsResize = options.precision == Precision.EXACT && (image.width != width || image.height != height)
            if (needsResize || image.width > maxSide || image.height > maxSide) {
                image.close()
                return@Decoder null
            }
            DecodeResult(EncodedCover(image, bytes.size.toLong()), isSampled = false)
        }
    }
}

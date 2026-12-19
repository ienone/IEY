package studio.iey

import coil3.BitmapImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.Precision
import coil3.transform.Transformation
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import studio.iey.feature.CoverDecoder
import studio.iey.feature.NetEaseCoverThumbnail
import kotlin.test.*

class CoverMemoryTest {
    private val context = PlatformContext.INSTANCE
    private val loader = ImageLoader.Builder(context).diskCache(null).components { add(CoverDecoder) }.build()

    @AfterTest fun close() = loader.shutdown()

    private fun cover(format: EncodedImageFormat = EncodedImageFormat.JPEG) = Bitmap().use { bitmap ->
        check(bitmap.allocN32Pixels(512, 512))
        bitmap.erase(0xffff0000.toInt())
        Image.makeFromBitmap(bitmap).use { image ->
            checkNotNull(image.encodeToData(format)).use { it.bytes }
        }
    }

    private suspend fun load(bytes: ByteArray, side: Int = 470, extra: ImageRequest.Builder.() -> Unit = {}) =
        assertIs<SuccessResult>(loader.execute(ImageRequest.Builder(context).data(bytes).size(side, side).apply {
            extras[NetEaseCoverThumbnail.enabled] = true
            precision(Precision.INEXACT)
            extra()
        }.build())).image

    @Test fun gridKeepsJpegAndDrawsAtDestinationSize() = runBlocking {
        val bytes = cover()
        val image = load(bytes)
        assertEquals(bytes.size.toLong(), image.size)
        Bitmap().use { result ->
            check(result.allocN32Pixels(128, 128))
            Canvas(result).use { canvas ->
                canvas.scale(128f / image.width, 128f / image.height)
                image.draw(canvas)
            }
            assertTrue((result.getColor(120, 120) ushr 16 and 255) > 245)
        }
    }

    @Test fun oversizedOriginalPngAndTransformationsUseBitmapDecoder() = runBlocking {
        val jpeg = cover()
        assertEquals(64, assertIs<BitmapImage>(load(jpeg, 64)).width)
        assertEquals(470, assertIs<BitmapImage>(load(jpeg) { precision(Precision.EXACT) }).width)
        assertIs<BitmapImage>(load(jpeg) { extras[NetEaseCoverThumbnail.enabled] = false })
        assertIs<BitmapImage>(load(cover(EncodedImageFormat.PNG)))
        var transformed = false
        val image = load(jpeg) {
            transformations(object : Transformation() {
                override val cacheKey = "test"
                override suspend fun transform(input: Bitmap, size: coil3.size.Size): Bitmap {
                    transformed = true
                    return input
                }
            })
        }
        assertTrue(transformed)
        assertIs<BitmapImage>(image)
        Unit
    }
}

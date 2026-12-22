package studio.iey.feature

import coil3.request.allowHardware
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import coil3.BitmapImage
import coil3.Image
import coil3.toBitmap
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import studio.iey.theme.AmbientPalette

private const val outputSide = 32
private const val block = 4
private const val sampleSide = outputSide * block

// Keep the CDN input independent of density, window size and which surface loads first.
internal fun paletteUrl(url: String?): String? {
    val match = publicCover.matchEntire(url ?: return null) ?: return null
    if (!match.groupValues[2].endsWith(".jpg", ignoreCase = true)) return null
    return url.substringBefore('?') + "?param=${sampleSide}y${sampleSide}"
}

internal suspend fun loadPaletteCover(context: PlatformContext, url: String): Image? {
    val request = ImageRequest.Builder(context).data(url)
        .size(sampleSide, sampleSide).precision(Precision.EXACT)
        .apply { allowHardware(false) }.build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
    return result?.image
}

// Average each 4x4 block before quantization so thin details contribute by area.
private fun artworkPixels(image: Image): IntArray? {
    val side = sampleSide
    val source = (image as? BitmapImage)?.bitmap ?: image.toBitmap(side, side)
    // A hardware cache hit may predate the software request. Leave Coil's
    // original untouched and copy only when the pixels aren't CPU-readable.
    val readable = if (source.config == Bitmap.Config.HARDWARE)
        source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    else source
    val sample = if (readable.width == side && readable.height == side) readable
        else Bitmap.createScaledBitmap(readable, side, side, true)
    val pixels = IntArray(side * side)
    try {
        sample.getPixels(pixels, 0, side, 0, 0, side, side)
    } finally {
        if (sample !== readable) sample.recycle()
        if (readable !== source) readable.recycle()
    }
    val output = IntArray(outputSide * outputSide)
    for (i in output.indices) {
        val start = (i / outputSide * side + i % outputSide) * block
        var r = 0
        var g = 0
        var b = 0
        var count = 0
        for (y in 0 until block) for (x in 0 until block) {
            val pixel = pixels[start + y * side + x]
            if (pixel ushr 24 != 255) continue
            r += pixel ushr 16 and 255
            g += pixel ushr 8 and 255
            b += pixel and 255
            count++
        }
        if (count > 0) {
            fun average(sum: Int) = (sum + count / 2) / count
            output[i] = (255 shl 24) or (average(r) shl 16) or (average(g) shl 8) or average(b)
        }
    }
    return output
}

internal fun extractAmbientPalette(image: Image): AmbientPalette? {
    val pixels = artworkPixels(image) ?: return null
    var count = 0
    for (pixel in pixels) if (pixel ushr 24 == 255) pixels[count++] = pixel
    if (count == 0) return null
    val populations = QuantizerCelebi.quantize(if (count == pixels.size) pixels else pixels.copyOf(count), 128)
    val ranked = Score.score(populations, desired = 3).map { Color(it) }
    return AmbientPalette(ranked.first(), ranked.getOrNull(1), ranked.getOrNull(2))
}

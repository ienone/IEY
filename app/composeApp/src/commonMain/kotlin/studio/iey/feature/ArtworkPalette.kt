package studio.iey.feature

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import studio.iey.theme.AmbientPalette

internal expect fun ImageRequest.Builder.enablePaletteSampling()

private const val outputSide = 32
private const val block = 4
private const val sampleSide = outputSide * block

// Keep the CDN input independent of density, window size and which surface loads first.
internal fun paletteUrl(url: String?): String? {
    val match = publicCover.matchEntire(url ?: return null) ?: return null
    if (!match.groupValues[2].endsWith(".jpg", ignoreCase = true)) return null
    return url.substringBefore('?') + "?param=${sampleSide}y${sampleSide}"
}

internal suspend fun loadPaletteCover(context: PlatformContext, url: String): Painter? {
    val request = ImageRequest.Builder(context).data(url)
        .size(sampleSide, sampleSide).precision(Precision.EXACT)
        .apply { enablePaletteSampling() }.build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
    return result?.image?.asPainter(context)
}

// Average each 4x4 block before quantization so thin details contribute by area.
private fun artworkPixels(image: Painter): IntArray {
    val side = sampleSide
    val sample = ImageBitmap(side, side)
    val size = Size(side.toFloat(), side.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(sample), size) {
        with(image) { draw(size) }
    }
    val pixels = IntArray(side * side)
    sample.readPixels(pixels)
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

internal fun extractAmbientPalette(image: Painter): AmbientPalette? {
    val pixels = artworkPixels(image)
    var count = 0
    for (pixel in pixels) if (pixel ushr 24 == 255) pixels[count++] = pixel
    if (count == 0) return null
    val populations = QuantizerCelebi.quantize(if (count == pixels.size) pixels else pixels.copyOf(count), 128)
    val ranked = Score.score(populations, desired = 3).map { Color(it) }
    return AmbientPalette(ranked.first(), ranked.getOrNull(1), ranked.getOrNull(2))
}

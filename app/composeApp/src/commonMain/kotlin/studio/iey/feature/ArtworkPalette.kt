package studio.iey.feature

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import coil3.request.ImageRequest
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import kotlin.math.sqrt
import studio.iey.theme.AmbientPalette

internal expect fun ImageRequest.Builder.enablePaletteSampling()

// Sample the decoded artwork, before cropping or crossfading it onto the UI.
private fun artworkPixels(image: Painter): IntArray {
    val side = 32
    val sample = ImageBitmap(side, side)
    val size = Size(side.toFloat(), side.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(sample), size) {
        with(image) { draw(size) }
    }
    val pixels = IntArray(side * side)
    sample.readPixels(pixels)
    return pixels
}

internal fun extractArtworkSeed(image: Painter): Color? {
    val pixels = artworkPixels(image).filter { it ushr 24 == 255 }
    if (pixels.isEmpty()) return null
    val populations = QuantizerCelebi.quantize(pixels.toIntArray(), 128)
    val dominant = populations.maxByOrNull { it.value }?.key ?: return null
    return Color(Score.score(populations, desired = 1, fallbackColorArgb = dominant).first())
}

internal fun extractAmbientPalette(image: Painter): AmbientPalette? {
    val pixels = artworkPixels(image)
    var count = 0
    for (pixel in pixels) if (pixel ushr 24 >= 128) pixels[count++] = pixel
    if (count == 0) return null

    // The four clusters partition one 32×32 buffer. Keep all per-pixel work on primitives.
    fun channel(pixel: Int, shift: Int) = pixel ushr shift and 255
    class Cluster(val start: Int, val end: Int) {
        val axis: Int
        val center: Int
        val variance: Int
        val color: Color
        val prominence: Float
        init {
            val sums = IntArray(3)
            val low = IntArray(3) { 255 }
            val high = IntArray(3)
            for (i in start until end) {
                for (c in 0..2) {
                    val value = channel(pixels[i], 16 - c * 8)
                    sums[c] += value
                    low[c] = minOf(low[c], value)
                    high[c] = maxOf(high[c], value)
                }
            }
            val widest = (0..2).maxBy { high[it] - low[it] }
            val size = end - start
            axis = 16 - widest * 8
            center = sums[widest] / size
            color = Color(sums[0] / size, sums[1] / size, sums[2] / size)
            var squared = 0
            for (i in start until end) {
                val delta = channel(pixels[i], axis) - center
                squared += delta * delta
            }
            variance = squared
            val peak = maxOf(color.red, color.green, color.blue)
            val chroma = peak - minOf(color.red, color.green, color.blue)
            prominence = chroma * peak * sqrt(chroma * size)
        }
    }
    val clusters = mutableListOf(Cluster(0, count))
    while (clusters.size < 4) {
        val split = clusters.maxBy { it.variance }
        if (split.variance == 0) break
        var mid = split.start
        for (i in split.start until split.end) {
            val pixel = pixels[i]
            if (channel(pixel, split.axis) <= split.center) {
                pixels[i] = pixels[mid]
                pixels[mid++] = pixel
            }
        }
        clusters.remove(split)
        clusters += Cluster(split.start, mid)
        clusters += Cluster(mid, split.end)
    }
    val accent = clusters.maxBy { it.prominence }
    val rest = (clusters - accent).sortedByDescending { it.color.luminance() }
    val colors = listOf(accent.color) + rest.map { it.color }
    fun stop(index: Int) = colors.getOrElse(index) { colors.last() }
    return AmbientPalette(stop(0), stop(1), stop(2), stop(3))
}

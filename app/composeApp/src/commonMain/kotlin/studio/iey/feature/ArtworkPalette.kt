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
    val opaque = artworkPixels(image).filter { it ushr 24 >= 128 }
    if (opaque.isEmpty()) return null

    // Quantize along the widest RGB axis. Splitting at the mean preserves
    // colored details in mostly white sleeves, such as a distant mountain range.
    fun channel(pixel: Int, shift: Int) = pixel ushr shift and 255
    class Cluster(val members: List<Int>) {
        val axis =
            listOf(16, 8, 0).maxBy { shift ->
                members.maxOf { channel(it, shift) } - members.minOf { channel(it, shift) }
            }

        fun mean(shift: Int) = members.sumOf { channel(it, shift) } / members.size

        val center = mean(axis)
        val variance = members.sumOf {
            val distance = channel(it, axis) - center
            distance * distance
        }
        val color = Color(mean(16), mean(8), mean(0))
        val prominence =
            with(color) {
                val peak = maxOf(red, green, blue)
                val chroma = peak - minOf(red, green, blue)
                chroma * peak * sqrt(chroma * members.size)
            }
    }
    val clusters = mutableListOf(Cluster(opaque))
    while (clusters.size < 4) {
        val split = clusters.maxBy { it.variance }
        if (split.variance == 0) break
        val (low, high) = split.members.partition { channel(it, split.axis) <= split.center }
        clusters.remove(split)
        clusters += Cluster(low)
        clusters += Cluster(high)
    }
    val accent = clusters.maxBy { it.prominence }
    val rest = (clusters - accent).sortedByDescending { it.color.luminance() }
    val colors = listOf(accent.color) + rest.map { it.color }
    fun stop(index: Int) = colors.getOrElse(index) { colors.last() }
    return AmbientPalette(stop(0), stop(1), stop(2), stop(3))
}

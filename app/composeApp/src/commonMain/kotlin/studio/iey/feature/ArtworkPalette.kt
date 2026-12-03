package studio.iey.feature

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import coil3.request.ImageRequest
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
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

internal fun extractAmbientPalette(image: Painter): AmbientPalette? {
    val pixels = artworkPixels(image)
    var count = 0
    for (pixel in pixels) if (pixel ushr 24 == 255) pixels[count++] = pixel
    if (count == 0) return null
    val populations = QuantizerCelebi.quantize(if (count == pixels.size) pixels else pixels.copyOf(count), 128)
    val ranked = Score.score(populations, desired = 3).map { Color(it) }
    return AmbientPalette(ranked.first(), ranked.getOrNull(1), ranked.getOrNull(2))
}

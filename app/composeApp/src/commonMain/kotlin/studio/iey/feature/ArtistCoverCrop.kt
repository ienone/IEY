package studio.iey.feature

import coil3.Bitmap
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.abs

internal object ArtistCoverCrop : Transformation() {
    override val cacheKey = "artist-cover-top-matte-v1"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap = cropArtistCover(input)
}

internal expect fun cropArtistCover(bitmap: Bitmap): Bitmap

// Only remove a short, flat border followed by a sharp, full-width change into a photo.
// Looking for the change as well as the flat area preserves sky and studio backdrops.
internal fun artistCoverTop(width: Int, height: Int, pixel: (Int, Int) -> Int): Int {
    if (width < 64 || height < 64) return 0
    val xs = IntArray(23) { (it + 1) * width / 24 }
    val base = pixel(width / 2, 0)
    fun distance(a: Int, b: Int) = maxOf(
        abs((a shr 16 and 255) - (b shr 16 and 255)),
        abs((a shr 8 and 255) - (b shr 8 and 255)),
        abs((a and 255) - (b and 255)),
    )
    val minimum = maxOf(2, height / 150)
    val boundary = (0 until height / 7).firstOrNull { y ->
        xs.count { distance(pixel(it, y), base) > 12 } >= 3
    } ?: return 0
    if (boundary < minimum) return 0
    val step = maxOf(1, height / 700)
    val inside = boundary + 2 * step
    val center = pixel(width / 2, inside)
    val changed = xs.count { distance(pixel(it, inside), base) > 14 }
    val varied = xs.count { distance(pixel(it, inside), center) > 18 }
    return if (changed > xs.size / 2 && varied >= xs.size / 3) boundary + step else 0
}

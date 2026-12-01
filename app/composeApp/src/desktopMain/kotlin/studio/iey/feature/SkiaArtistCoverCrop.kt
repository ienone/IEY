package studio.iey.feature

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.IRect

internal actual fun cropArtistCover(bitmap: Bitmap): Bitmap {
    val top = artistCoverTop(bitmap.width, bitmap.height, bitmap::getColor)
    if (top == 0) return bitmap
    val cropped = Bitmap()
    if (bitmap.extractSubset(cropped, IRect.makeLTRB(0, top, bitmap.width, bitmap.height))) return cropped
    cropped.close()
    return bitmap
}

package studio.iey.feature

import android.graphics.Bitmap

internal actual fun cropArtistCover(bitmap: Bitmap): Bitmap {
    val top = artistCoverTop(bitmap.width, bitmap.height, bitmap::getPixel)
    return if (top == 0) bitmap
    else Bitmap.createBitmap(bitmap, 0, top, bitmap.width, bitmap.height - top)
}

package studio.iey.feature

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import coil3.BitmapImage
import coil3.transform.Transformation
import coil3.request.ImageRequest
import coil3.request.allowHardware

internal actual fun ImageRequest.Builder.enablePaletteSampling() {
    allowHardware(false)
}

internal actual fun captionArtworkTransformation(radius: Float, sample: (suspend (Painter) -> Unit)?): Transformation? = null

// Called on the palette worker. The quantizer already draws into a 32 × 32
// software canvas. Only hardware images need a readable copy. Coil owns the source.
internal fun listSamplePainter(image: coil3.Image): Painter? {
    val bitmap = (image as? BitmapImage)?.bitmap ?: return null
    val readable = if (bitmap.config == Bitmap.Config.HARDWARE)
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    else bitmap
    return BitmapPainter(readable.asImageBitmap())
}

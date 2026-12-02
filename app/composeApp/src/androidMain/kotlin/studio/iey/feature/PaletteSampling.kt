package studio.iey.feature

import androidx.compose.ui.graphics.painter.Painter
import coil3.transform.Transformation
import coil3.request.ImageRequest
import coil3.request.allowHardware

internal actual fun ImageRequest.Builder.enablePaletteSampling() {
    allowHardware(false)
}

internal actual fun captionArtworkTransformation(radius: Float, sample: (suspend (Painter) -> Unit)?): Transformation? = null

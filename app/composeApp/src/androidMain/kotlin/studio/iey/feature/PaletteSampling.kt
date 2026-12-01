package studio.iey.feature

import coil3.request.ImageRequest
import coil3.request.allowHardware

internal actual fun ImageRequest.Builder.enablePaletteSampling() {
    allowHardware(false)
}

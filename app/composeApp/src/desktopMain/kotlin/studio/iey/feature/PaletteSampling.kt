package studio.iey.feature

import coil3.request.ImageRequest

// Desktop decodes to a CPU-readable Skia bitmap.
internal fun ImageRequest.Builder.enablePaletteSampling() = Unit

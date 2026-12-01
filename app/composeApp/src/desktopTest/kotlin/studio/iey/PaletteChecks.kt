package studio.iey

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import kotlin.test.assertTrue
import studio.iey.feature.OuterLyricAlpha
import studio.iey.feature.RemainingTrackAlpha
import studio.iey.theme.AmbientPalette
import studio.iey.theme.ambientScheme
import studio.iey.theme.tones

internal fun Color.hex() = "#%06X".format(toArgb() and 0xffffff)

internal fun contrast(foreground: Color, background: Color): Float {
    val a = foreground.compositeOver(background).luminance()
    val b = background.luminance()
    return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
}

internal fun verifyAmbientContrast(name: String, palette: AmbientPalette) {
    for (dark in listOf(false, true)) {
        val scheme = ambientScheme(palette, dark)
        val backgrounds = tones(palette, dark) + scheme.surface
        fun minimum(ink: Color) = backgrounds.minOf { contrast(ink, it) }
        val text = minimum(scheme.onSurface)
        val lyric = minimum(scheme.onSurface.copy(alpha = OuterLyricAlpha))
        val track = minimum(scheme.onSurface.copy(alpha = RemainingTrackAlpha))
        val primary = minimum(scheme.primary)
        val measurement =
            "%s dark=%s text=%.2f primary=%.2f outerLyrics=%.2f track=%.2f"
                .format(
                    name,
                    dark,
                    text,
                    primary,
                    lyric,
                    track,
                )
        println(measurement)
        assertTrue(text >= 7f && primary >= 4.5f && lyric >= 3f && track >= 3f, measurement)
    }
}

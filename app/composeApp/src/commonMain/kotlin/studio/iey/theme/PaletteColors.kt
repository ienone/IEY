@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
import androidx.compose.runtime.compositionLocalOf
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.scheme.*

enum class PaletteStyle(val label: String) {
    Cmf("CMF"),
    Fidelity("原调"),
    Content("邻近"),
    Expressive("表现"),
    Vibrant("鲜明"),
    TonalSpot("柔和"),
    Neutral("淡雅"),
    Monochrome("黑白"),
    Rainbow("彩虹"),
    FruitSalad("果彩");

    companion object {
        fun restore(value: String?) = entries.firstOrNull { it.name == value } ?: Cmf
    }
}

internal val LocalHighContrastDark = compositionLocalOf { false }
internal val LocalPaletteStyle = compositionLocalOf { PaletteStyle.Cmf }

// Score order matters. CMF takes up to two seeds. Only the flowing background uses the third.
data class AmbientPalette(val c0: Color, val second: Color? = null, val third: Color? = null) {
    val colors get() = listOfNotNull(c0, second, third)

    // The artwork cache owns the seeds. Resolve only the styles and modes actually displayed.
    private fun variants(dark: Boolean, contrast: Boolean = false) = PaletteStyle.entries.map { style ->
        lazy { PaletteColors(this, dark, style, contrast) }
    }
    private val light by lazy { variants(false) }
    private val night by lazy { variants(true) }
    private val black by lazy { variants(true, true) }
    internal fun resolve(dark: Boolean, style: PaletteStyle, highContrastDark: Boolean = false): PaletteColors {
        val variants = when {
            !dark -> light
            highContrastDark -> black
            else -> night
        }
        return variants[style.ordinal].value
    }
}

internal class PaletteColors(palette: AmbientPalette, dark: Boolean, style: PaletteStyle, highContrast: Boolean) {
    private val contrast = if (highContrast) .5 else 0.0
    private val seed = Hct.fromInt(palette.c0.toArgb())
    val roles: DynamicScheme = when (style) {
        PaletteStyle.Cmf -> SchemeCmf(listOfNotNull(seed, palette.second?.let { Hct.fromInt(it.toArgb()) }), dark, contrast)
        PaletteStyle.Content -> SchemeContent(seed, dark, contrast)
        PaletteStyle.Fidelity -> SchemeFidelity(seed, dark, contrast)
        PaletteStyle.Expressive -> SchemeExpressive(seed, dark, contrast)
        PaletteStyle.Vibrant -> SchemeVibrant(seed, dark, contrast)
        PaletteStyle.TonalSpot -> SchemeTonalSpot(seed, dark, contrast)
        PaletteStyle.Neutral -> SchemeNeutral(seed, dark, contrast)
        PaletteStyle.Monochrome -> SchemeMonochrome(seed, dark, contrast)
        PaletteStyle.Rainbow -> SchemeRainbow(seed, dark, contrast)
        PaletteStyle.FruitSalad -> SchemeFruitSalad(seed, dark, contrast)
    }
    val scheme by lazy {
        val colors = materialColors(roles, dark)
        if (highContrast) colors.copy(background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
            surfaceContainerLowest = Color.Black, surfaceContainerLow = Color.Black) else colors
    }
}

internal fun ambientScheme(palette: AmbientPalette, dark: Boolean, style: PaletteStyle = PaletteStyle.Cmf, highContrastDark: Boolean = false) =
    palette.resolve(dark, style, highContrastDark).scheme

@Composable
internal fun paletteScheme(palette: AmbientPalette, dark: Boolean) =
    ambientScheme(palette, dark, LocalPaletteStyle.current, LocalHighContrastDark.current)

private fun materialColors(roles: DynamicScheme, dark: Boolean): ColorScheme {
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Color(roles.primary),
        onPrimary = Color(roles.onPrimary),
        primaryContainer = Color(roles.primaryContainer),
        onPrimaryContainer = Color(roles.onPrimaryContainer),
        inversePrimary = Color(roles.inversePrimary),
        secondary = Color(roles.secondary),
        onSecondary = Color(roles.onSecondary),
        secondaryContainer = Color(roles.secondaryContainer),
        onSecondaryContainer = Color(roles.onSecondaryContainer),
        tertiary = Color(roles.tertiary),
        onTertiary = Color(roles.onTertiary),
        tertiaryContainer = Color(roles.tertiaryContainer),
        onTertiaryContainer = Color(roles.onTertiaryContainer),
        background = Color(roles.background),
        onBackground = Color(roles.onBackground),
        surface = Color(roles.surface),
        onSurface = Color(roles.onSurface),
        surfaceVariant = Color(roles.surfaceVariant),
        onSurfaceVariant = Color(roles.onSurfaceVariant),
        inverseSurface = Color(roles.inverseSurface),
        inverseOnSurface = Color(roles.inverseOnSurface),
        surfaceTint = Color(roles.surfaceTint),
        outline = Color(roles.outline),
        outlineVariant = Color(roles.outlineVariant),
        surfaceDim = Color(roles.surfaceDim),
        surfaceBright = Color(roles.surfaceBright),
        surfaceContainerLowest = Color(roles.surfaceContainerLowest),
        surfaceContainerLow = Color(roles.surfaceContainerLow),
        surfaceContainer = Color(roles.surfaceContainer),
        surfaceContainerHigh = Color(roles.surfaceContainerHigh),
        surfaceContainerHighest = Color(roles.surfaceContainerHighest),
        scrim = Color(roles.scrim),
        primaryFixed = Color(roles.primaryFixed),
        primaryFixedDim = Color(roles.primaryFixedDim),
        secondaryFixed = Color(roles.secondaryFixed),
        secondaryFixedDim = Color(roles.secondaryFixedDim),
        tertiaryFixed = Color(roles.tertiaryFixed),
        tertiaryFixedDim = Color(roles.tertiaryFixedDim),
        onPrimaryFixed = Color(roles.onPrimaryFixed),
        onPrimaryFixedVariant = Color(roles.onPrimaryFixedVariant),
        onSecondaryFixed = Color(roles.onSecondaryFixed),
        onSecondaryFixedVariant = Color(roles.onSecondaryFixedVariant),
        onTertiaryFixed = Color(roles.onTertiaryFixed),
        onTertiaryFixedVariant = Color(roles.onTertiaryFixedVariant),
        error = Color(roles.error),
        onError = Color(roles.onError),
        errorContainer = Color(roles.errorContainer),
        onErrorContainer = Color(roles.onErrorContainer),
    )
}

// Resolve HCT once per seed. Only interpolate the resulting colors during playback transitions.
@Composable
internal fun animatedRoles(target: ColorScheme, motion: MotionScheme): ColorScheme {
    @Composable fun smooth(color: Color) = animateColorAsState(color, motion.slowEffectsSpec()).value
    return target.copy(
        primaryFixed = smooth(target.primaryFixed),
        primaryFixedDim = smooth(target.primaryFixedDim),
        secondaryFixed = smooth(target.secondaryFixed),
        secondaryFixedDim = smooth(target.secondaryFixedDim),
        tertiaryFixed = smooth(target.tertiaryFixed),
        tertiaryFixedDim = smooth(target.tertiaryFixedDim),
        onPrimaryFixed = smooth(target.onPrimaryFixed),
        onPrimaryFixedVariant = smooth(target.onPrimaryFixedVariant),
        onSecondaryFixed = smooth(target.onSecondaryFixed),
        onSecondaryFixedVariant = smooth(target.onSecondaryFixedVariant),
        onTertiaryFixed = smooth(target.onTertiaryFixed),
        onTertiaryFixedVariant = smooth(target.onTertiaryFixedVariant),
        primary = smooth(target.primary),
        onPrimary = smooth(target.onPrimary),
        primaryContainer = smooth(target.primaryContainer),
        onPrimaryContainer = smooth(target.onPrimaryContainer),
        inversePrimary = smooth(target.inversePrimary),
        secondary = smooth(target.secondary),
        onSecondary = smooth(target.onSecondary),
        secondaryContainer = smooth(target.secondaryContainer),
        onSecondaryContainer = smooth(target.onSecondaryContainer),
        tertiary = smooth(target.tertiary),
        onTertiary = smooth(target.onTertiary),
        tertiaryContainer = smooth(target.tertiaryContainer),
        onTertiaryContainer = smooth(target.onTertiaryContainer),
        background = smooth(target.background),
        onBackground = smooth(target.onBackground),
        surface = smooth(target.surface),
        onSurface = smooth(target.onSurface),
        surfaceVariant = smooth(target.surfaceVariant),
        onSurfaceVariant = smooth(target.onSurfaceVariant),
        inverseSurface = smooth(target.inverseSurface),
        inverseOnSurface = smooth(target.inverseOnSurface),
        surfaceTint = smooth(target.surfaceTint),
        outline = smooth(target.outline),
        outlineVariant = smooth(target.outlineVariant),
        surfaceDim = smooth(target.surfaceDim),
        surfaceBright = smooth(target.surfaceBright),
        surfaceContainerLowest = smooth(target.surfaceContainerLowest),
        surfaceContainerLow = smooth(target.surfaceContainerLow),
        surfaceContainer = smooth(target.surfaceContainer),
        surfaceContainerHigh = smooth(target.surfaceContainerHigh),
        surfaceContainerHighest = smooth(target.surfaceContainerHighest),
    )
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.theme

import androidx.collection.LruCache
import androidx.compose.animation.core.animate
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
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

    internal fun resolve(dark: Boolean, style: PaletteStyle, highContrastDark: Boolean = false): PaletteColors =
        checkNotNull(resolved[SchemeKey(this, dark, style, dark && highContrastDark)])
}

// Hundreds of covers can stay in the artwork history. Keep their seeds cheap and
// bound the much larger HCT schemes independently, including settings previews.
private data class SchemeKey(val palette: AmbientPalette, val dark: Boolean, val style: PaletteStyle, val contrast: Boolean)

private val resolved = object : LruCache<SchemeKey, PaletteColors>(48) {
    override fun create(key: SchemeKey) = PaletteColors(key.palette, key.dark, key.style, key.contrast)
}

// Build a private set of HCT roles before publishing. Never share partially
// computed dynamic colours or lock the UI while a neighbour is being prepared.
internal fun prepareScheme(palette: AmbientPalette, dark: Boolean, style: PaletteStyle, contrast: Boolean) {
    val key = SchemeKey(palette, dark, style, dark && contrast)
    if (resolved.snapshot().containsKey(key)) return
    val prepared = PaletteColors(palette, dark, style, key.contrast)
    prepared.scheme
    resolved.put(key, prepared)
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
    // One clock keeps all foreground/background pairs in step. On interruption
    // continue from the last displayed scheme, including during rapid track changes.
    var displayed by remember { mutableStateOf(target) }
    LaunchedEffect(target, motion) {
        val start = displayed
        if (start != target) {
            animate(0f, 1f, animationSpec = motion.slowEffectsSpec()) { fraction, _ ->
                displayed = interpolate(start, target, fraction.coerceIn(0f, 1f))
            }
            displayed = target
        }
    }
    return displayed
}

private fun interpolate(start: ColorScheme, target: ColorScheme, fraction: Float): ColorScheme {
    return target.copy(
        error = lerp(start.error, target.error, fraction),
        onError = lerp(start.onError, target.onError, fraction),
        errorContainer = lerp(start.errorContainer, target.errorContainer, fraction),
        onErrorContainer = lerp(start.onErrorContainer, target.onErrorContainer, fraction),
        scrim = lerp(start.scrim, target.scrim, fraction),
        primaryFixed = lerp(start.primaryFixed, target.primaryFixed, fraction),
        primaryFixedDim = lerp(start.primaryFixedDim, target.primaryFixedDim, fraction),
        secondaryFixed = lerp(start.secondaryFixed, target.secondaryFixed, fraction),
        secondaryFixedDim = lerp(start.secondaryFixedDim, target.secondaryFixedDim, fraction),
        tertiaryFixed = lerp(start.tertiaryFixed, target.tertiaryFixed, fraction),
        tertiaryFixedDim = lerp(start.tertiaryFixedDim, target.tertiaryFixedDim, fraction),
        onPrimaryFixed = lerp(start.onPrimaryFixed, target.onPrimaryFixed, fraction),
        onPrimaryFixedVariant = lerp(start.onPrimaryFixedVariant, target.onPrimaryFixedVariant, fraction),
        onSecondaryFixed = lerp(start.onSecondaryFixed, target.onSecondaryFixed, fraction),
        onSecondaryFixedVariant = lerp(start.onSecondaryFixedVariant, target.onSecondaryFixedVariant, fraction),
        onTertiaryFixed = lerp(start.onTertiaryFixed, target.onTertiaryFixed, fraction),
        onTertiaryFixedVariant = lerp(start.onTertiaryFixedVariant, target.onTertiaryFixedVariant, fraction),
        primary = lerp(start.primary, target.primary, fraction),
        onPrimary = lerp(start.onPrimary, target.onPrimary, fraction),
        primaryContainer = lerp(start.primaryContainer, target.primaryContainer, fraction),
        onPrimaryContainer = lerp(start.onPrimaryContainer, target.onPrimaryContainer, fraction),
        inversePrimary = lerp(start.inversePrimary, target.inversePrimary, fraction),
        secondary = lerp(start.secondary, target.secondary, fraction),
        onSecondary = lerp(start.onSecondary, target.onSecondary, fraction),
        secondaryContainer = lerp(start.secondaryContainer, target.secondaryContainer, fraction),
        onSecondaryContainer = lerp(start.onSecondaryContainer, target.onSecondaryContainer, fraction),
        tertiary = lerp(start.tertiary, target.tertiary, fraction),
        onTertiary = lerp(start.onTertiary, target.onTertiary, fraction),
        tertiaryContainer = lerp(start.tertiaryContainer, target.tertiaryContainer, fraction),
        onTertiaryContainer = lerp(start.onTertiaryContainer, target.onTertiaryContainer, fraction),
        background = lerp(start.background, target.background, fraction),
        onBackground = lerp(start.onBackground, target.onBackground, fraction),
        surface = lerp(start.surface, target.surface, fraction),
        onSurface = lerp(start.onSurface, target.onSurface, fraction),
        surfaceVariant = lerp(start.surfaceVariant, target.surfaceVariant, fraction),
        onSurfaceVariant = lerp(start.onSurfaceVariant, target.onSurfaceVariant, fraction),
        inverseSurface = lerp(start.inverseSurface, target.inverseSurface, fraction),
        inverseOnSurface = lerp(start.inverseOnSurface, target.inverseOnSurface, fraction),
        surfaceTint = lerp(start.surfaceTint, target.surfaceTint, fraction),
        outline = lerp(start.outline, target.outline, fraction),
        outlineVariant = lerp(start.outlineVariant, target.outlineVariant, fraction),
        surfaceDim = lerp(start.surfaceDim, target.surfaceDim, fraction),
        surfaceBright = lerp(start.surfaceBright, target.surfaceBright, fraction),
        surfaceContainerLowest = lerp(start.surfaceContainerLowest, target.surfaceContainerLowest, fraction),
        surfaceContainerLow = lerp(start.surfaceContainerLow, target.surfaceContainerLow, fraction),
        surfaceContainer = lerp(start.surfaceContainer, target.surfaceContainer, fraction),
        surfaceContainerHigh = lerp(start.surfaceContainerHigh, target.surfaceContainerHigh, fraction),
        surfaceContainerHighest = lerp(start.surfaceContainerHighest, target.surfaceContainerHighest, fraction),
    )
}

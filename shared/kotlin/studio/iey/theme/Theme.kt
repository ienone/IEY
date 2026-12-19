@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

internal data class SystemColors(val light: ColorScheme, val dark: ColorScheme)
internal val LocalSystemColors = staticCompositionLocalOf<SystemColors?> { null }

internal fun SystemColors.scheme(darkMode: Boolean, contrast: Boolean): ColorScheme = when {
    !darkMode -> light
    !contrast -> dark
    else -> dark.copy(background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black, surfaceContainerLow = Color.Black)
}

enum class BackgroundStyle(val label: String) {
    PlayerStageOnly("仅播放器"),
    FullAmbientFlow("整个应用（实验性）"),
    PureTheme("关闭"),
}

enum class SizeClass {
    Compact,
    Medium,
    Expanded,
}

internal val DesktopContentTop = 62.dp
internal val DesktopContentEdge = 14.dp
internal val ContentCornerRadius = 36.dp
internal val DetailBackSize = 48.dp
internal val DetailBackInset = ContentCornerRadius - DetailBackSize / 2

data class IeyDensityTokens(
    val size: SizeClass,
    val gutter: Dp,
    val row: Dp = 56.dp,
    val maxContent: Dp = 1120.dp,
    val viewportHeight: Dp = Dp.Infinity,
) {
    companion object {
        fun at(width: Dp) =
            when {
                width < 600.dp -> IeyDensityTokens(SizeClass.Compact, 18.dp, row = 64.dp)
                width < 840.dp -> IeyDensityTokens(SizeClass.Medium, 24.dp, row = 58.dp)
                else -> IeyDensityTokens(SizeClass.Expanded, 32.dp, row = 56.dp)
            }
    }
}

private val ieyTypography =
    Typography().let { base ->
        base.copy(
            headlineLarge =
                base.headlineLarge.copy(
                    fontSize = 32.sp,
                    lineHeight = 40.sp,
                    fontWeight = FontWeight.Bold,
                ),
            titleLarge =
                base.titleLarge.copy(
                    fontSize = 22.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            titleMedium =
                base.titleMedium.copy(
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                ),
            bodySmall =
                base.bodySmall.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Normal,
                ),
        )
    }

private object ReducedMotion : MotionScheme {
    override fun <T> defaultSpatialSpec() = snap<T>()
    override fun <T> fastSpatialSpec() = snap<T>()
    override fun <T> slowSpatialSpec() = snap<T>()
    override fun <T> defaultEffectsSpec() = tween<T>(90, easing = LinearEasing)
    override fun <T> fastEffectsSpec() = defaultEffectsSpec<T>()
    override fun <T> slowEffectsSpec() = defaultEffectsSpec<T>()
}

internal val motionEnabled: Boolean
    @Composable get() = MaterialTheme.motionScheme !== ReducedMotion

internal val loadingAnimationEnabled: Boolean
    @Composable get() = LocalVisualActivity.current && motionEnabled

@Composable
fun IeyTheme(raw: AmbientPalette, dark: Boolean, reducedMotion: Boolean = false, style: PaletteStyle = PaletteStyle.Cmf, highContrastDark: Boolean = false, systemColors: Boolean = false, content: @Composable (AmbientPalette) -> Unit) {
    val motion = remember(reducedMotion) { if (reducedMotion) ReducedMotion else MotionScheme.expressive() }
    val system = LocalSystemColors.current.takeIf { systemColors }
    val colors = if (system == null) rememberThemeColors(raw, dark, motion, style, highContrastDark) else {
        val scheme = remember(system, dark, highContrastDark) { system.scheme(dark, highContrastDark) }
        ThemeColors(AmbientPalette(scheme.primary, scheme.secondary, scheme.tertiary), animatedRoles(scheme, motion))
    }
    MaterialExpressiveTheme(colorScheme = colors.scheme, motionScheme = motion, typography = ieyTypography) {
        CompositionLocalProvider(LocalHighContrastDark provides highContrastDark, LocalPaletteStyle provides style, LocalContentColor provides colors.scheme.onSurface) { content(colors.palette) }
    }
}

private data class ThemeColors(val palette: AmbientPalette, val scheme: ColorScheme)

@Composable
private fun rememberThemeColors(raw: AmbientPalette, dark: Boolean, motion: MotionScheme, style: PaletteStyle = LocalPaletteStyle.current,
    highContrastDark: Boolean = LocalHighContrastDark.current): ThemeColors {
    val target = remember(raw, dark, style, highContrastDark) { ambientScheme(raw, dark, style, highContrastDark) }
    return ThemeColors(raw, key(dark) { animatedRoles(target, motion) })
}

// Resolve the cover once. Only playback surfaces and the current row subscribe to track changes.
private val LocalPlayback = compositionLocalOf<ThemeColors?> { null }

internal val playbackScheme: ColorScheme
    @Composable get() = LocalPlayback.current?.scheme ?: MaterialTheme.colorScheme

@Composable
internal fun ProvidePlayback(raw: AmbientPalette, dark: Boolean, content: @Composable () -> Unit) {
    val colors = rememberThemeColors(raw, dark, MaterialTheme.motionScheme)
    CompositionLocalProvider(LocalPlayback provides colors, content = content)
}

@Composable
internal fun SurfaceTheme(colors: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, motionScheme = MaterialTheme.motionScheme) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
    }
}

@Composable
internal fun PlaybackTheme(content: @Composable (AmbientPalette) -> Unit) {
    val colors = checkNotNull(LocalPlayback.current)
    SurfaceTheme(colors.scheme) { content(colors.palette) }
}

// Keep large selections translucent in character, with an opaque result over scrolling artwork.
internal fun selectionSurface(surface: Color, accent: Color) = lerp(surface, accent, if (surface.luminance() < .5f) .15f else .10f)

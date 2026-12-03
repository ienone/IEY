@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.hypot

data class AmbientPalette(val c0: Color, val c1: Color, val c2: Color, val c3: Color) {
    val colors
        get() = listOf(c0, c1, c2, c3)
}

enum class BackgroundStyle(val label: String) {
    PlayerStageOnly("仅播放器"),
    FullAmbientFlow("整个应用"),
    PureTheme("关闭"),
}

enum class SizeClass {
    Compact,
    Medium,
    Expanded,
}

internal val ContentCornerRadius = 28.dp
internal val DetailBackSize = 48.dp
internal val DetailBackInset = ContentCornerRadius - DetailBackSize / 2

data class IeyDensityTokens(
    val size: SizeClass,
    val gutter: Dp,
    val row: Dp = 56.dp,
    val maxContent: Dp = 1120.dp,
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

private fun Color.tone(lightness: Float, chromaLimit: Float): Color {
    val lab = convert(ColorSpaces.Oklab)
    val gain = minOf(1f, chromaLimit / hypot(lab.green, lab.blue).coerceAtLeast(.001f))
    return Color(lightness, lab.green * gain, lab.blue * gain, 1f, ColorSpaces.Oklab)
        .convert(ColorSpaces.Srgb)
}

private fun Color.counterAccent(companion: Color): Color {
    val lead = convert(ColorSpaces.Oklab)
    val other = companion.convert(ColorSpaces.Oklab)
    val otherChroma = hypot(other.green, other.blue)
    val distinct = otherChroma > .08f && lead.green * other.green + lead.blue * other.blue <= 0f
    val hue = when {
        distinct -> kotlin.math.atan2(other.blue, other.green)
        hypot(lead.green, lead.blue) < .025f -> 2.95f
        else -> kotlin.math.atan2(lead.blue, lead.green) + 2.40f
    }
    return Color(.68f, kotlin.math.cos(hue) * .17f, kotlin.math.sin(hue) * .17f, 1f, ColorSpaces.Oklab)
}

internal data class FmPalette(
    val paper: Color,
    val ink: Color,
    val wave: Color,
    val play: Color,
    val pause: Color,
    val onButton: Color,
)

internal fun AmbientPalette.fmPalette(dark: Boolean): FmPalette {
    // c0 is the prominent cover color. Pick a companion from the actual cover by hue/chroma distance.
    val lead = c0.convert(ColorSpaces.Oklab)
    val companion = listOf(c1, c2, c3).maxBy {
        val lab = it.convert(ColorSpaces.Oklab)
        hypot(lab.green - lead.green, lab.blue - lead.blue) + .5f * hypot(lab.green, lab.blue)
    }
    // White type and black linework are common companions. Tint these with the lead
    // so a monochrome detail on a colorful cover doesn't make pause look disabled.
    val accent = lerp(c0, companion, .65f)
    return FmPalette(
        paper = c0.tone(if (dark) .28f else .94f, .085f),
        ink = c0.tone(if (dark) .96f else .20f, .025f),
        wave = c0.counterAccent(companion).tone(if (dark) .82f else .44f, .16f),
        play = c0.tone(if (dark) .88f else .40f, .17f),
        pause = accent.tone(if (dark) .76f else .49f, .14f),
        onButton = c0.tone(if (dark) .17f else .98f, .022f),
    )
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

private fun AmbientPalette.primaryColors(dark: Boolean): Pair<Color, Color> {
    val stops = colors.map { it.convert(ColorSpaces.Oklab) }
    // Oklab b is negative for blue. Check every stop so a vivid detail keeps its accent.
    val coolNeutral =
        stops.all { hypot(it.green, it.blue) <= .06f } &&
            stops.sumOf { it.blue.toDouble() } <= .004 * stops.size
    if (coolNeutral)
        return if (dark) Color(0xff90caf9) to Color(0xff06243d)
        else Color(0xff15578a) to Color.White
    val accent = c0.tone(if (dark) .82f else .47f, .15f)
    return accent to if (dark) Color(0xff221c20) else Color.White
}

private object ReducedMotion : MotionScheme {
    override fun <T> defaultSpatialSpec() = snap<T>()
    override fun <T> fastSpatialSpec() = snap<T>()
    override fun <T> slowSpatialSpec() = snap<T>()
    override fun <T> defaultEffectsSpec() = tween<T>(90, easing = LinearEasing)
    override fun <T> fastEffectsSpec() = defaultEffectsSpec<T>()
    override fun <T> slowEffectsSpec() = defaultEffectsSpec<T>()
}

internal val loadingAnimationEnabled: Boolean
    @Composable get() = LocalVisualActivity.current && MaterialTheme.motionScheme !== ReducedMotion

@Composable
fun IeyTheme(raw: AmbientPalette, dark: Boolean, reducedMotion: Boolean = false, content: @Composable (AmbientPalette) -> Unit) {
    val motion = remember(reducedMotion) { if (reducedMotion) ReducedMotion else MotionScheme.expressive() }
    @Composable
    fun smooth(color: Color) = animateColorAsState(color, motion.slowEffectsSpec()).value
    val p = AmbientPalette(smooth(raw.c0), smooth(raw.c1), smooth(raw.c2), smooth(raw.c3))

    val target = remember(raw, dark) { raw.primaryColors(dark) }
    val action = key(dark) { smooth(target.first) to smooth(target.second) }
    val scheme = remember(p, dark, action) { ambientScheme(p, dark, action) }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = motion,
        typography = ieyTypography,
    ) {
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface) { content(p) }
    }
}

internal fun ambientScheme(
    p: AmbientPalette,
    dark: Boolean,
    action: Pair<Color, Color> = p.primaryColors(dark),
): ColorScheme {
    val paper = lerp(p.c3, p.c1, .28f)
    fun tone(seed: Color, day: Float, night: Float, chroma: Float) =
        seed.tone(if (dark) night else day, chroma)
    val backdrop = lerp(paper, p.c0, .70f)
    val surface = tone(backdrop, .975f, .18f, .012f)
    val ink = tone(paper, .22f, .96f, .014f)
    val container = tone(action.first, .90f, .39f, .115f)
    val onAccent = if (dark) Color(0xff221c20) else Color.White
    val tertiarySeed = p.c0.counterAccent(p.c2)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = action.first,
        onPrimary = action.second,
        primaryContainer = container,
        onPrimaryContainer = ink,
        inversePrimary = tone(p.c0, .82f, .47f, .15f),
        secondary = tone(p.c1, .45f, .81f, .13f),
        onSecondary = onAccent,
        secondaryContainer = tone(p.c1, .90f, .35f, .09f),
        onSecondaryContainer = ink,
        tertiary = tone(tertiarySeed, .44f, .85f, .15f),
        onTertiary = onAccent,
        tertiaryContainer = tone(tertiarySeed, .91f, .38f, .115f),
        onTertiaryContainer = ink,
        surface = surface,
        background = surface,
        onBackground = ink,
        onSurface = ink,
        inverseSurface = tone(backdrop, .25f, .92f, .018f),
        inverseOnSurface = tone(paper, .96f, .20f, .014f),
        surfaceTint = action.first,
        surfaceVariant = tone(paper, .90f, .30f, .03f),
        onSurfaceVariant = tone(paper, .43f, .79f, .024f),
        surfaceDim = tone(backdrop, .90f, .16f, .015f),
        surfaceBright = tone(backdrop, .99f, .34f, .018f),
        surfaceContainerLowest = tone(backdrop, .99f, .14f, .012f),
        surfaceContainerLow = tone(backdrop, .94f, .235f, .021f),
        surfaceContainer = tone(paper, .94f, .245f, .026f),
        surfaceContainerHigh = tone(paper, .925f, .27f, .03f),
        surfaceContainerHighest = tone(paper, .905f, .30f, .032f),
        outlineVariant = tone(paper, .80f, .41f, .032f),
        outline = tone(paper, .54f, .65f, .032f),
    )
}

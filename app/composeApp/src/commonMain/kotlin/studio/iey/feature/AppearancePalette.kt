package studio.iey.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

@Composable
internal fun AppearancePalette(s: PlayerState, bottom: androidx.compose.ui.unit.Dp) {
    val source = s.basePalette
    val system = LocalSystemColors.current.takeIf { s.systemColors }
    val light = system?.light ?: ambientScheme(source, false, s.paletteStyle)
    val dark = system?.scheme(true, s.highContrastDark) ?: ambientScheme(source, true, s.paletteStyle, s.highContrastDark)
    SettingsGroup("明暗模式") {
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("theme-mode-row").padding(12.dp),
            contentAlignment = Alignment.Center) {
            val shortLabel = maxWidth < 220.dp * LocalDensity.current.fontScale
            Row(Modifier.widthIn(max = 476.dp).fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                for (mode in listOf(ThemeMode.Light, ThemeMode.Dark, ThemeMode.System)) {
                    val selected = mode == s.themeMode
                    val cs = MaterialTheme.colorScheme
                    val shape = RoundedCornerShape(16.dp)
                    Column(Modifier.weight(1f).clip(shape)
                        .selectable(selected, role = Role.RadioButton) { s.themeMode = mode }.padding(3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Canvas(Modifier.fillMaxWidth().aspectRatio(1.75f).clip(shape)
                            .border(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant, shape)) {
                            drawPlayer(if (mode == ThemeMode.Dark) dark else light)
                            if (mode == ThemeMode.System) {
                                val split = Path().apply {
                                    moveTo(size.width * .68f, 0f)
                                    lineTo(size.width, 0f)
                                    lineTo(size.width, size.height)
                                    lineTo(size.width * .32f, size.height)
                                    close()
                                }
                                clipPath(split) { drawPlayer(dark) }
                            }
                        }
                        Text(if (shortLabel && mode == ThemeMode.System) "自动" else mode.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) cs.primary else cs.onSurface)
                    }
                }
            }
        }
        RowDivider()
        Row(Modifier.fillMaxWidth().toggleable(s.highContrastDark, role = Role.Switch) { s.highContrastDark = it }
            .padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("高对比度深色主题", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(s.highContrastDark, onCheckedChange = null)
        }
    }
    if (LocalSystemColors.current != null) SegmentedSettings("主题色") {
        toggle("使用系统主题色", s.systemColors) { s.systemColors = it }
    }
    if (system == null) SettingsGroup("调色板") {
        var picking by remember { mutableStateOf(false) }
        BaseSwatches(s, picking) { picking = it }
        if (picking) CustomColorPicker(s, bottom) { picking = false }
        RowDivider()
        StyleChoices(s)
    }
}

// Both halves of the system preview use identical geometry so the track and cover line up.
private fun DrawScope.drawPlayer(cs: ColorScheme) {
    val w = size.width
    val h = size.height
    fun bar(color: Color, x: Float, y: Float, width: Float, height: Float, radius: Float = height / 2) {
        drawRoundRect(color, Offset(x, y), Size(width, height), CornerRadius(radius))
    }
    drawRect(cs.surface)
    val pad = h * .14f
    val side = h * .42f
    bar(cs.tertiaryContainer, pad, pad, side, side, side * .23f)
    val center = Offset(pad + side / 2, pad + side / 2)
    drawCircle(cs.tertiary, side * .37f, center)
    drawCircle(cs.onTertiary, side * .10f, center)
    val start = pad * 1.7f + side
    val width = w - start - pad
    bar(cs.onSurface, start, h * .21f, width * .85f, h * .075f)
    bar(cs.onSurfaceVariant, start, h * .38f, width * .54f, h * .055f)
    val y = h * .78f
    bar(cs.surfaceContainerHighest, pad, y - h * .022f, w - pad * 2 - h * .35f, h * .044f)
    bar(cs.primary, pad, y - h * .022f, (w - pad * 2 - h * .35f) * .59f, h * .044f)
    val x = w - pad - h * .12f
    drawCircle(cs.primary, h * .12f, Offset(x, y))
    drawPath(Path().apply {
        moveTo(x - h * .03f, y - h * .055f)
        lineTo(x + h * .052f, y)
        lineTo(x - h * .03f, y + h * .055f)
        close()
    }, cs.onPrimary)
}

@Composable
private fun BaseSwatches(s: PlayerState, picking: Boolean, expand: (Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).selectableGroup()) {
        val columns = when {
            maxWidth >= 528.dp -> 11
            maxWidth >= 288.dp -> 6
            else -> (maxWidth / 48.dp).toInt().coerceAtLeast(1)
        }
        val cell = maxWidth / columns
        Column {
            for (row in (AppPalette.entries + listOf(null)).chunked(columns)) {
                Row {
                    for (choice in row) {
                        var focused by remember { mutableStateOf(false) }
                        val cellModifier = Modifier.width(cell).height(52.dp)
                            .onFocusChanged { focused = it.isFocused }
                            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                        if (choice == null) {
                            Box(cellModifier.testTag("custom-color")
                                .semantics { contentDescription = "自定义颜色"; selected = s.usingCustom }
                                .clickable(interactionSource = null, indication = null, role = Role.Button) { expand(!picking) },
                                contentAlignment = Alignment.Center) {
                                val rgb = s.customRgb
                                val bg = if (rgb == null) MaterialTheme.colorScheme.surfaceContainerHighest else Color(rgb or 0xff000000.toInt())
                                Box(Modifier.size(40.dp).background(bg, CircleShape)
                                    .border(if (s.usingCustom) 2.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                    contentAlignment = Alignment.Center) {
                                    Symbol(Glyph.Palette, color = if (bg.luminance() > .35f) Color.Black else Color.White)
                                }
                            }
                            continue
                        }
                        val selected = !s.usingCustom && choice == s.appPalette
                        val colors = paletteScheme(choice.palette, s.dark)
                        Box(cellModifier.clip(CircleShape)
                            .testTag("base-palette-${choice.name}").semantics { contentDescription = choice.label }
                            .selectable(selected, interactionSource = null, indication = null, role = Role.RadioButton) {
                                expand(false)
                                s.appPalette = choice
                            },
                            contentAlignment = Alignment.Center) {
                            Box(Modifier.size(40.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawRect(choice.palette.c0)
                                    drawRect(colors.primary, Offset(0f, size.height / 2), Size(size.width / 2, size.height / 2))
                                    drawRect(colors.tertiary, Offset(size.width / 2, size.height / 2), Size(size.width / 2, size.height / 2))
                                }
                                if (selected) Box(Modifier.size(23.dp).background(colors.onSurface, CircleShape),
                                    contentAlignment = Alignment.Center) {
                                    CompositionLocalProvider(LocalContentColor provides colors.surface) {
                                        SegmentedButtonDefaults.ActiveIcon()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleChoices(s: PlayerState) {
    val cs = MaterialTheme.colorScheme
    val source = s.sampledPalette ?: s.basePalette
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val inline = maxWidth >= 508.dp * scale
        val width = if (inline) maxWidth - 88.dp * scale else maxWidth
        val columns = ((width + 4.dp) / (48.dp * scale + 4.dp)).toInt().coerceIn(1, 5)
        val cell = (width - 4.dp * (columns - 1)) / columns
        val grid: @Composable () -> Unit = {
            Column(Modifier.width(width).selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in PaletteStyle.entries.chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (style in row) {
                            val active = s.paletteStyle == style
                            val colors = ambientScheme(source, s.dark, style, s.highContrastDark)
                            val shape = RoundedCornerShape(14.dp)
                            val item = Modifier.width(cell).heightIn(min = 48.dp).clip(shape)
                                .then(if (active) Modifier.background(cs.secondaryContainer).border(1.dp, cs.primary, shape) else Modifier)
                                .testTag("palette-style-${style.name}")
                                .selectable(active, role = Role.RadioButton) { s.paletteStyle = style }
                            val content: @Composable () -> Unit = {
                                Row(Modifier.size(32.dp, 18.dp).clip(CircleShape)) {
                                    for (color in listOf(colors.primary, colors.secondary, colors.tertiary)) {
                                        Spacer(Modifier.weight(1f).fillMaxHeight().background(color))
                                    }
                                }
                                Text(style.label, style = MaterialTheme.typography.labelLarge,
                                    color = if (active) cs.onSecondaryContainer else cs.onSurface)
                            }
                            if (cell < 42.dp + 38.dp * scale) {
                                Column(item.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) { content() }
                            } else Row(item, verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) { content() }
                        }
                    }
                }
            }
        }
        if (inline) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("取色风格", Modifier.width(88.dp * scale).padding(start = 4.dp), style = MaterialTheme.typography.bodyLarge)
            grid()
        } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("取色风格", Modifier.padding(start = 4.dp, top = 4.dp), style = MaterialTheme.typography.bodyLarge)
            grid()
        }
    }
}

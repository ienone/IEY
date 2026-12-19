package studio.iey.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import studio.iey.navigation.PlayerState
import studio.iey.navigation.editingPlaybackText

private data class Hsv(val hue: Float, val saturation: Float, val value: Float) {
    val color get() = Color.hsv(hue, saturation, value)
    val hex get() = (color.toArgb() and 0xffffff).toString(16).padStart(6, '0').uppercase()
}

private fun Color.hsv(): Hsv {
    val high = maxOf(red, green, blue)
    val delta = high - minOf(red, green, blue)
    if (delta == 0f) return Hsv(0f, 0f, high)
    val sector = when (high) {
        red -> (green - blue) / delta
        green -> (blue - red) / delta + 2f
        else -> (red - green) / delta + 4f
    }
    return Hsv((sector * 60f + 360f) % 360f, delta / high, high)
}

@Composable
private fun Modifier.pick(update: (Float, Float) -> Unit): Modifier {
    val latest by rememberUpdatedState(update)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var change = down
            while (true) {
                latest((change.position.x / size.width).coerceIn(0f, 1f), (change.position.y / size.height).coerceIn(0f, 1f))
                change.consume()
                if (!change.pressed) break
                change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            }
        }
    }
}

@Composable
internal fun CustomColorPicker(s: PlayerState, bottom: Dp, close: () -> Unit) {
    var hsv by remember { mutableStateOf((s.customRgb?.let { Color(it or 0xff000000.toInt()) } ?: s.basePalette.c0).hsv()) }
    var hex by remember { mutableStateOf(hsv.hex) }
    fun pick(next: Hsv) { hsv = next; hex = next.hex }
    val spectrum = remember { (0..6).map { Color.hsv(it * 60f, 1f, 1f) } }
    val reveal = remember { BringIntoViewRequester() }
    val inset = with(LocalDensity.current) { bottom.toPx() }
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(height) {
        if (height > 0) reveal.bringIntoView(Rect(0f, 0f, 1f, height + inset))
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(reveal).onSizeChanged { height = it.height }
        .padding(horizontal = 16.dp).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(14.dp))
            .semantics {
                contentDescription = "饱和度和明度"
                stateDescription = "饱和度 ${(hsv.saturation * 100).toInt()}%，明度 ${(hsv.value * 100).toInt()}%"
            }.onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = if (event.isShiftPressed) .1f else .01f
                when (event.key) {
                    Key.DirectionLeft -> pick(hsv.copy(saturation = (hsv.saturation - step).coerceAtLeast(0f)))
                    Key.DirectionRight -> pick(hsv.copy(saturation = (hsv.saturation + step).coerceAtMost(1f)))
                    Key.DirectionUp -> pick(hsv.copy(value = (hsv.value + step).coerceAtMost(1f)))
                    Key.DirectionDown -> pick(hsv.copy(value = (hsv.value - step).coerceAtLeast(0f)))
                    else -> return@onKeyEvent false
                }
                true
            }.focusable()
            .pick { x, y -> pick(hsv.copy(saturation = x, value = 1f - y)) }) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hsv.hue, 1f, 1f))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val point = Offset(hsv.saturation * size.width, (1f - hsv.value) * size.height)
            drawCircle(Color.Black, 9.dp.toPx(), point, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 9.dp.toPx(), point, style = Stroke(2.dp.toPx()))
        }
        IeySlider(
            value = hsv.hue, onValueChange = { pick(hsv.copy(hue = it)) }, valueRange = 0f..360f,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "色相" },
            track = {
                Canvas(Modifier.fillMaxWidth().height(20.dp).clip(CircleShape)) {
                    drawRect(Brush.horizontalGradient(if (layoutDirection == LayoutDirection.Rtl) spectrum.asReversed() else spectrum))
                }
            },
        )
        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(32.dp).background(hsv.color, CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            OutlinedTextField(hex, { value ->
                val digits = value.trim().removePrefix("#")
                if (digits.length <= 6 && digits.all { it.digitToIntOrNull(16) != null }) {
                    hex = digits
                    if (digits.length == 6) hsv = Color(digits.toInt(16) or 0xff000000.toInt()).hsv()
                }
            }, Modifier.weight(1f).widthIn(min = 128.dp * LocalDensity.current.fontScale).editingPlaybackText()
                .testTag("custom-hex"), singleLine = true,
                prefix = { Text("#") }, label = { Text("HEX") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(close) { Text("取消") }
                Button({ s.useCustomColor(hex.toInt(16)); close() }, enabled = hex.length == 6) { Text("应用") }
            }
        }
    }
}

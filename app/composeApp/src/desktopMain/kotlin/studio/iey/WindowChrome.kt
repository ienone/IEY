package studio.iey

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import studio.iey.navigation.PlayerState
import studio.iey.theme.ambientScheme

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun WindowScope.WindowChrome(player: PlayerState, state: WindowState, close: () -> Unit) {
    val scheme = remember(player.appPalette, player.dark) { ambientScheme(player.appPalette.palette, player.dark) }
    fun zoom() {
        state.placement = if (state.placement == WindowPlacement.Floating) WindowPlacement.Maximized else WindowPlacement.Floating
    }
    Row(Modifier.fillMaxWidth().height(28.dp).background(scheme.surfaceContainer).padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        WindowButton("关闭窗口", Color(0xfffa6059), close)
        WindowButton("最小化窗口", Color(0xfff8bc3e)) { state.isMinimized = true }
        WindowButton("切换全屏", Color(0xff31c950)) {
            state.placement = if (state.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen
        }
        WindowDraggableArea(Modifier.weight(1f).fillMaxHeight()) {
            Spacer(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Press) { event ->
                val mouse = event.nativeEvent as? java.awt.event.MouseEvent
                if (mouse?.clickCount == 2 && mouse.button == java.awt.event.MouseEvent.BUTTON1) zoom()
            })
        }
    }
}

@Composable
private fun WindowButton(label: String, color: Color, click: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Box(Modifier.size(24.dp).clip(CircleShape).clickable(interaction, null, role = Role.Button, onClick = click)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(13.dp)) {
            drawCircle(color)
            if (hover) {
                val r = size.width * .21f
                fun stroke(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(Color.Black.copy(alpha = .72f),
                    center + Offset(x1 * r, y1 * r), center + Offset(x2 * r, y2 * r), 1.dp.toPx())
                when (label) {
                    "关闭窗口" -> { stroke(-1f, -1f, 1f, 1f); stroke(1f, -1f, -1f, 1f) }
                    "最小化窗口" -> stroke(-1f, 0f, 1f, 0f)
                    else -> { stroke(-1f, 1f, 1f, -1f); stroke(0f, -1f, 1f, -1f); stroke(1f, -1f, 1f, 0f) }
                }
            }
        }
    }
}

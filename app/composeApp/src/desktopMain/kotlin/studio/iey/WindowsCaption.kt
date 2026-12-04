package studio.iey

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

internal val captionSize = DpSize(138.dp, 36.dp)

// An undecorated frame has no native non-client area to exclude the taskbar.
internal fun trackWorkArea(frame: Frame): AutoCloseable {
    fun update() {
        val screen = frame.graphicsConfiguration
        val insets = frame.toolkit.getScreenInsets(screen)
        val bounds = Rectangle(screen.bounds.x + insets.left, screen.bounds.y + insets.top,
            screen.bounds.width - insets.left - insets.right, screen.bounds.height - insets.top - insets.bottom)
        if (frame.maximizedBounds != bounds) frame.maximizedBounds = bounds
    }
    val listener = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) = update()
    }
    update()
    frame.addComponentListener(listener)
    return AutoCloseable { frame.removeComponentListener(listener) }
}

@Composable
internal fun WindowsCaption(state: WindowState, dark: Boolean, close: () -> Unit) {
    val maximized = state.placement == WindowPlacement.Maximized
    val ink = if (dark) Color.White else Color.Black
    Row(Modifier.width(captionSize.width).height(captionSize.height)) {
        @Composable
        fun Button(label: String, danger: Boolean = false, click: () -> Unit,
                   draw: androidx.compose.ui.graphics.drawscope.DrawScope.(Color) -> Unit) {
            val interactions = remember { MutableInteractionSource() }
            val hovered by interactions.collectIsHoveredAsState()
            val pressed by interactions.collectIsPressedAsState()
            val focused by interactions.collectIsFocusedAsState()
            val active = hovered || pressed || focused
            val fill = when {
                !active -> Color.Transparent
                danger -> Color(if (pressed) 0xffb91423 else 0xffc42b1c)
                else -> ink.copy(alpha = if (pressed) .16f else .09f)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().background(fill)
                .clickable(interactions, indication = null, role = Role.Button, onClick = click)
                .semantics { contentDescription = label }) {
                draw(if (danger && active) Color.White else ink.copy(alpha = .86f))
            }
        }
        Button("最小化", click = { state.isMinimized = true }) { color ->
            val half = 5.dp.toPx()
            drawLine(color, center - Offset(half, 0f), center + Offset(half, 0f), 1.dp.toPx())
        }
        Button(if (maximized) "还原" else "最大化", click = {
            state.placement = if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized
        }) { color ->
            val r = 5.dp.toPx()
            val d = if (maximized) 2.dp.toPx() else 0f
            val w = 1.dp.toPx()
            drawRect(color, center + Offset(-r, -r + d), Size(2*r-d, 2*r-d), style = Stroke(w))
            if (maximized) {
                val a = center + Offset(-r+d, -r)
                val b = center + Offset(r, -r)
                val c = center + Offset(r, r-d)
                drawLine(color, a, b, w)
                drawLine(color, b, c, w)
                drawLine(color, a, a + Offset(0f, d), w)
                drawLine(color, c, c - Offset(d, 0f), w)
            }
        }
        Button("关闭窗口", danger = true, click = close) { color ->
            val r = 5.dp.toPx()
            for (x in listOf(-r, r)) drawLine(color, center - Offset(x, r), center + Offset(x, r), 1.dp.toPx())
        }
    }
}

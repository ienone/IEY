package studio.iey

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import java.awt.Desktop
import java.awt.EventQueue
import java.awt.Frame
import java.awt.desktop.AppReopenedListener
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.navigateHistory

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun WindowScope.WindowDragArea(modifier: Modifier, state: WindowState, player: PlayerState? = null) {
    val swipe = remember { HeaderSwipe() }
    WindowDraggableArea(modifier) {
        Spacer(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Scroll) { event ->
            // Only the blank drag region owns this gesture. Carousels keep horizontal scrolling.
            val change = event.changes.firstOrNull() ?: return@onPointerEvent
            swipe.scroll(change.uptimeMillis, change.scrollDelta.x)?.let { player?.navigateHistory(it) }
        }.onPointerEvent(PointerEventType.Press) { event ->
            val mouse = event.nativeEvent as? java.awt.event.MouseEvent
            if (mouse?.clickCount == 2 && mouse.button == java.awt.event.MouseEvent.BUTTON1) {
                state.placement = if (state.placement == WindowPlacement.Floating)
                    WindowPlacement.Maximized else WindowPlacement.Floating
            }
        })
    }
}

// Trackpad momentum can deliver many wheel events after the fingers lift.
internal class HeaderSwipe {
    private var last = 0L
    private var distance = 0f
    private var handled = false

    fun scroll(time: Long, horizontal: Float): Boolean? {
        if (time - last > 250) {
            distance = 0f
            handled = false
        }
        last = time
        distance += horizontal
        if (handled || kotlin.math.abs(distance) < 4f) return null
        handled = true
        return distance < 0f
    }
}

internal interface MacWindowApi : com.sun.jna.Library {
    fun iey_window_toggle_fullscreen()
}

// Keep the native title bar and its Space, tiling and accessibility behavior.
internal fun installMacWindow(window: JFrame, close: () -> Unit, reopen: () -> Unit, quit: () -> Unit): AutoCloseable {
    window.rootPane.apply {
        putClientProperty("apple.awt.fullWindowContent", true)
        putClientProperty("apple.awt.transparentTitleBar", true)
        putClientProperty("apple.awt.windowTitleVisible", false)
    }
    val desktop = Desktop.getDesktop()
    val listener = AppReopenedListener { EventQueue.invokeLater(reopen) }
    desktop.addAppEventListener(listener)
    desktop.setQuitHandler { _, response ->
        // Let awaitApplication finish saving playback and releasing audio.
        response.cancelQuit()
        EventQueue.invokeLater(quit)
    }
    val native by lazy { com.sun.jna.Native.load("iey_ffi", MacWindowApi::class.java) }
    window.jMenuBar = JMenuBar().apply {
        add(JMenu("窗口").apply {
            add(JMenuItem("关闭窗口").apply {
                accelerator = KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.META_DOWN_MASK)
                addActionListener { close() }
            })
            add(JMenuItem("最小化").apply {
                accelerator = KeyStroke.getKeyStroke(KeyEvent.VK_M, InputEvent.META_DOWN_MASK)
                addActionListener { window.extendedState = window.extendedState or Frame.ICONIFIED }
            })
            add(JMenuItem("切换全屏").apply {
                accelerator = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.META_DOWN_MASK or InputEvent.CTRL_DOWN_MASK)
                addActionListener { native.iey_window_toggle_fullscreen() }
            })
        })
    }
    return AutoCloseable {
        desktop.removeAppEventListener(listener)
        desktop.setQuitHandler(null)
        window.jMenuBar = null
    }
}

package studio.iey

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.awt.ComposeWindow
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import studio.iey.navigation.PageVisit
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
    fun iey_window_buffers(handle: Long, release: Int)
    fun iey_window_flush()
    fun iey_window_trim_host(handle: Long)
    fun iey_trim_allocations()
}

private val macWindowApi by lazy { com.sun.jna.Native.load("iey_ffi", MacWindowApi::class.java) }

internal fun releaseWindowBuffers(window: ComposeWindow) {
    macWindowApi.iey_window_buffers(window.windowHandle, 1)
}

@Composable
internal fun MacWindowResources(window: ComposeWindow, nativeReady: Boolean) {
    if (nativeReady) {
        LaunchedEffect(window, LocalWindowInfo.current.containerSize) {
            delay(1000)
            if (window.isShowing) macWindowApi.iey_window_trim_host(window.windowHandle)
        }
    }
    DisposableEffect(window, nativeReady) {
        fun configure() {
            // Setting the minimum earlier can resize a new peer before Compose restores its bounds.
            window.minimumSize = java.awt.Dimension(600, 480)
            if (nativeReady) {
                macWindowApi.iey_window_buffers(window.windowHandle, 0)
                window.repaint()
            }
        }
        val listener = object : java.awt.event.WindowAdapter() {
            override fun windowOpened(event: java.awt.event.WindowEvent) = configure()
        }
        if (window.isShowing) configure() else window.addWindowListener(listener)
        onDispose {
            window.removeWindowListener(listener)
            // Let Compose finish disposing the peer before committing the EDT's layer changes.
            if (nativeReady) EventQueue.invokeLater { macWindowApi.iey_window_flush() }
        }
    }
}

// Page transitions leave empty native allocation pages behind. Return them
// after the transition, never on the render thread or on a repeating timer.
@Composable
internal fun MacPageResources(state: PlayerState) {
    LaunchedEffect(state) {
        var last = TimeSource.Monotonic.markNow()
        snapshotFlow {
            val visit = state.currentVisit
            val grid = (visit as? PageVisit.Plaza)?.browser?.scroll
            Triple(visit.id, state.expansionTarget, grid?.firstVisibleItemIndex)
        }.drop(1).collectLatest {
            // Debounce rapid switches and grid scrolling, but still service
            // the last transition if it fell within the cooldown.
            delay(maxOf(800.milliseconds, 4.seconds - last.elapsedNow()))
            withContext(Dispatchers.IO) { macWindowApi.iey_trim_allocations() }
            last = TimeSource.Monotonic.markNow()
        }
    }
}

internal fun installMacApplication(reopen: () -> Unit, quit: () -> Unit): AutoCloseable {
    val desktop = Desktop.getDesktop()
    val listener = AppReopenedListener { EventQueue.invokeLater(reopen) }
    desktop.addAppEventListener(listener)
    desktop.setQuitHandler { _, response ->
        // Let awaitApplication finish saving playback and releasing audio.
        response.cancelQuit()
        EventQueue.invokeLater(quit)
    }
    return AutoCloseable {
        desktop.removeAppEventListener(listener)
        desktop.setQuitHandler(null)
    }
}

// Keep the native title bar and its Space, tiling and accessibility behavior.
internal fun installMacWindow(window: JFrame, close: () -> Unit): AutoCloseable {
    // Skiko double-buffers the Metal layer. Swing only hosts it; a second full-size
    // backing texture for the empty frame costs another 17 MiB at 2560 x 1700.
    window.rootPane.isDoubleBuffered = false
    (window.contentPane as? JComponent)?.isDoubleBuffered = false
    window.rootPane.apply {
        putClientProperty("apple.awt.fullWindowContent", true)
        putClientProperty("apple.awt.transparentTitleBar", true)
        putClientProperty("apple.awt.windowTitleVisible", false)
    }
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
                addActionListener { macWindowApi.iey_window_toggle_fullscreen() }
            })
        })
    }
    return AutoCloseable { window.jMenuBar = null }
}

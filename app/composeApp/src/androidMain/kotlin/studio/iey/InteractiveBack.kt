package studio.iey

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.navigationevent.*
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import kotlin.math.abs
import studio.iey.navigation.RoutePreviewFraction

// Android can report progress = 1 while the finger is still moving. Keep the last
// part of the transition for release, including the outgoing page's final fade.
@Composable
internal fun InteractiveBack(content: @Composable () -> Unit) {
    val parent = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
    val owner = rememberNavigationEventDispatcherOwner(parent = null)
    val width = rememberUpdatedState(LocalWindowInfo.current.containerSize.width)
    DisposableEffect(parent, owner) {
        val input = SwipeInput { width.value }
        parent.addHandler(input.handler)
        owner.navigationEventDispatcher.addInput(input)
        onDispose {
            owner.navigationEventDispatcher.removeInput(input)
            input.handler.remove()
        }
    }
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner, content = content)
}

private class SwipeInput(val width: () -> Int) : NavigationEventInput() {
    private var origin = 0f
    private var hasCoordinates = false

    val handler = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) {
            origin = event.touchX
            hasCoordinates = false
            dispatchOnBackStarted(event)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            val distance = abs(event.touchX - origin)
            if (distance > 0f && distance.isFinite()) hasCoordinates = true
            val progress = if (hasCoordinates && distance.isFinite() && width() > 0) {
                distance / width()
            } else event.progress
            dispatchOnBackProgressed(NavigationEvent(event.swipeEdge, progress.coerceIn(0f, 1f) * RoutePreviewFraction,
                event.touchX, event.touchY, event.frameTimeMillis))
        }

        override fun onBackCancelled() = dispatchOnBackCancelled()
        override fun onBackCompleted() = dispatchOnBackCompleted()
    }

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        handler.isBackEnabled = hasEnabledHandlers
    }
}

package studio.iey

import androidx.compose.runtime.*
import androidx.navigationevent.*
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import studio.iey.navigation.RoutePreviewFraction

// Android can report progress = 1 while the finger is still moving. Keep the last
// part of the transition for release, including the outgoing page's final fade.
@Composable
internal fun InteractiveBack(content: @Composable () -> Unit) {
    val parent = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
    val owner = rememberNavigationEventDispatcherOwner(parent = null)
    DisposableEffect(parent, owner) {
        val input = SwipeInput()
        parent.addHandler(input.handler)
        owner.navigationEventDispatcher.addInput(input)
        onDispose {
            owner.navigationEventDispatcher.removeInput(input)
            input.handler.remove()
        }
    }
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner, content = content)
}

private class SwipeInput : NavigationEventInput() {
    val handler = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) = dispatchOnBackStarted(event)

        override fun onBackProgressed(event: NavigationEvent) {
            // Use one continuous signal even when an OEM omits or repeats touch coordinates.
            val progress = event.progress.coerceIn(0f, 1f) * RoutePreviewFraction
            dispatchOnBackProgressed(NavigationEvent(event.swipeEdge, progress,
                event.touchX, event.touchY, event.frameTimeMillis))
        }

        override fun onBackCancelled() = dispatchOnBackCancelled()
        override fun onBackCompleted() = dispatchOnBackCompleted()
    }

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        handler.isBackEnabled = hasEnabledHandlers
    }
}

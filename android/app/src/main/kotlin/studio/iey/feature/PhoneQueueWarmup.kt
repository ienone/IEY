package studio.iey.feature

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import studio.iey.navigation.PlayerState
import studio.iey.theme.LocalVisualActivity

private suspend fun SubcomposeLayoutState.prepare(bounds: Constraints, content: @Composable () -> Unit) {
    val paused = createPausedPrecomposition("queue", content)
    val handle = try {
        // Yield at Compose checkpoints. A single measurement can still exceed this budget.
        do {
            withFrameNanos { }
            val start = TimeSource.Monotonic.markNow()
        } while (!paused.resume { start.elapsedNow().inWholeMilliseconds >= 2 })
        // A snapshot change can invalidate a completed slot if we yield before apply.
        paused.apply()
    } catch (e: Throwable) {
        paused.cancel()
        throw e
    }
    try {
        // Release before returning to input dispatch, including on measurement failure.
        handle.premeasure(0, bounds)
    } finally {
        handle.dispose()
    }
}

// Warm the queue header and at most two rows once, after the first idle period.
// This is never placed and cannot download images or retain an offscreen queue.
@Composable
internal fun PreparePhoneQueue(s: PlayerState, swipe: PlayerSwipe) {
    if (swipe.preparedQueue || !LocalVisualActivity.current || s.nav.pane != null || s.together.multi != null) return
    val state = remember { SubcomposeLayoutState() }
    val density = LocalDensity.current
    SubcomposeLayout(state, Modifier.clearAndSetSemantics { }) { layout(0, 0) {} }
    LaunchedEffect(state, s.track?.id) {
        snapshotFlow { swipe.page == 0f && swipe.song == 0f }.collectLatest { idle ->
            if (!idle) return@collectLatest
            delay(520)
            val bounds = with(density) { Constraints.fixed(360.dp.roundToPx(), 270.dp.roundToPx()) }
            state.prepare(bounds) {
                CompositionLocalProvider(LocalRemoteArtwork provides false) {
                    QueueContent(s, Modifier, phone = true)
                }
            }
            swipe.preparedQueue = true
        }
    }
}

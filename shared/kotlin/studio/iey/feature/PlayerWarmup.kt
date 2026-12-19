package studio.iey.feature

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import studio.iey.navigation.PlayerState
import studio.iey.theme.LocalVisualActivity

// One pass per desktop window. Measurement loads the same code as the real player.
// Never place the children, draw a duplicate cover, or keep a second player alive.
internal class PlayerWarmup(private val quietMillis: Long = 800) {
    private var finished by mutableStateOf(false)
    private enum class Part { Controls, Tools, Backdrop, Queue, Lyrics }

    private val activity = MutableStateFlow(0L)
    private var next: Part? = Part.Controls

    val input: Modifier get() = if (finished) Modifier else observeInput
    private val observeInput = Modifier
        .onPreviewKeyEvent { activity.value++; false }
        .pointerInput(this) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial)
                    activity.value++
                }
            }
        }

    @Composable
    fun Prepare(s: PlayerState, opening: Boolean, split: Boolean, controls: @Composable () -> Unit,
        tools: @Composable () -> Unit, backdrop: @Composable () -> Unit) {
        if (finished) return
        if (opening) {
            SideEffect { finished = true }
            return
        }
        if (!LocalVisualActivity.current || s.pane != null || s.loginVisible) return
        val lyrics = !s.verses?.lines.isNullOrEmpty()
        val state = remember { SubcomposeLayoutState() }
        val density = LocalDensity.current
        SubcomposeLayout(state, Modifier.clearAndSetSemantics { }) { layout(0, 0) {} }
        LaunchedEffect(s.track?.id, lyrics, s.lyricsFailed) {
            activity.collectLatest {
                delay(quietMillis)
                while (true) {
                    val part = next ?: break
                    if (part == Part.Lyrics && !lyrics) {
                        if (s.verses == null && !s.lyricsFailed) return@collectLatest
                        break
                    }
                    val bounds = with(density) {
                        // Limit the lazy list to a few rows. The toolbar chooses actions during measurement.
                        val height = when (part) {
                            Part.Lyrics -> 160.dp
                            Part.Queue -> 270.dp
                            else -> 480.dp
                        }
                        Constraints.fixed(420.dp.roundToPx(), height.roundToPx())
                    }
                    state.prepare(part, bounds, measure = part != Part.Backdrop) {
                        Box {
                            when (part) {
                                Part.Controls -> controls()
                                Part.Tools -> tools()
                                Part.Backdrop -> backdrop()
                                Part.Queue -> CompositionLocalProvider(LocalRemoteArtwork provides false,
                                    LocalDemoArtwork provides false) { QueueContent(s, Modifier) }
                                Part.Lyrics -> Lyrics(s, compact = !split)
                            }
                        }
                    }
                    next = Part.entries.getOrNull(part.ordinal + 1)
                }
                finished = true
            }
        }
    }
}

private suspend fun SubcomposeLayoutState.prepare(part: Any, bounds: Constraints, measure: Boolean = true, content: @Composable () -> Unit) {
    val paused = createPausedPrecomposition(part, content)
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
        if (measure) handle.premeasure(0, bounds)
    } finally {
        handle.dispose()
    }
}

// Warm the queue header and at most two rows once, after the first idle period.
// This is never placed and cannot download images or retain an offscreen queue.
@Composable
internal fun PreparePhoneQueue(s: PlayerState, swipe: PlayerSwipe) {
    if (swipe.preparedQueue || !LocalVisualActivity.current || s.pane != null || s.together?.multi != null) return
    val state = remember { SubcomposeLayoutState() }
    val density = LocalDensity.current
    SubcomposeLayout(state, Modifier.clearAndSetSemantics { }) { layout(0, 0) {} }
    LaunchedEffect(state, s.track?.id) {
        snapshotFlow { swipe.page == 0f && swipe.song == 0f }.collectLatest { idle ->
            if (!idle) return@collectLatest
            delay(520)
            val bounds = with(density) { Constraints.fixed(360.dp.roundToPx(), 270.dp.roundToPx()) }
            state.prepare("queue", bounds) {
                CompositionLocalProvider(LocalRemoteArtwork provides false, LocalDemoArtwork provides false) {
                    QueueContent(s, Modifier, phone = true)
                }
            }
            swipe.preparedQueue = true
        }
    }
}

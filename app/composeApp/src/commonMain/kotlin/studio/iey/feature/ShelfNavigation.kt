package studio.iey.feature

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.material3.carousel.CarouselState
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import studio.iey.theme.*

internal fun Modifier.shelfKeys(move: (Int) -> Unit) = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isMetaPressed ||
        event.isAltPressed || event.isShiftPressed) return@onPreviewKeyEvent false
    when (event.key) {
        Key.DirectionLeft -> move(-1)
        Key.DirectionRight -> move(1)
        else -> return@onPreviewKeyEvent false
    }
    true
}

@Composable
internal fun rememberShelfNavigation(count: Int, reduced: Boolean): ShelfNavigation {
    val state = rememberCarouselState { count }
    val scope = rememberCoroutineScope()
    return remember(state, count, reduced) { ShelfNavigation(state, count, reduced, scope) }
}

internal class ShelfNavigation(
    val state: CarouselState,
    private val count: Int,
    private val reduced: Boolean,
    private val scope: CoroutineScope,
) {
    private var stride = 0f
    private var pendingFocus by mutableStateOf<Int?>(null)

    @Composable
    fun Arrows(label: String) {
        if (LocalMobileUi.current || count < 2) return
        fun step(direction: Int) {
            scope.launch {
                // Several large cards can share a snap position. Move one measured card
                // instead of assuming the pager's current index advances at each snap.
                state.animateScrollBy(direction * stride, tween(if (reduced) 0 else 220))
            }
        }
        Action(Glyph.Back, "$label，向前翻", { step(-1) }, ActionTone.Ghost, 40.dp)
        Action(Glyph.Forward, "$label，向后翻", { step(1) }, ActionTone.Ghost, 40.dp)
    }

    @Composable
    fun item(index: Int): Modifier {
        if (LocalMobileUi.current) return Modifier
        val gap = with(LocalDensity.current) { 8.dp.toPx() }
        val requester = remember { FocusRequester() }
        if (pendingFocus == index) LaunchedEffect(index) {
            requester.requestFocus()
            pendingFocus = null
        }
        return Modifier.onSizeChanged { stride = it.width + gap }.focusRequester(requester).shelfKeys { delta ->
            val next = (index + delta).coerceIn(0, count - 1)
            if (next != index) {
                pendingFocus = next
                scope.launch {
                    if (reduced) state.scrollToItem(next) else state.animateScrollToItem(next)
                }
            }
        }
    }
}

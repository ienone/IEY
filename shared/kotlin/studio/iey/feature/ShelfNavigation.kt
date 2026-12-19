package studio.iey.feature

import androidx.compose.material3.carousel.CarouselState
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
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
    private val focus = ShelfFocus()

    @Composable
    fun item(index: Int): Modifier =
        focus.item(index, count) { next ->
            scope.launch {
                if (reduced) state.scrollToItem(next) else state.animateScrollToItem(next)
            }
        }
}

@Composable
internal fun rememberListShelf(count: Int, reduced: Boolean): ListShelf {
    val scroll = rememberLazyListState()
    val focus = remember { ShelfFocus() }
    val scope = rememberCoroutineScope()
    return remember(scroll, count, reduced) { ListShelf(scroll, focus, scope, count, reduced) }
}

internal class ListShelf(
    val scroll: LazyListState,
    private val focus: ShelfFocus,
    private val scope: CoroutineScope,
    private val count: Int,
    private val reduced: Boolean,
) {
    private fun reveal(index: Int) {
        if (index !in 0 until count) return
        scope.launch {
            if (reduced) scroll.scrollToItem(index) else scroll.animateScrollToItem(index)
        }
    }

    @Composable
    fun item(index: Int) = focus.item(index, count, ::reveal)
}

internal class ShelfFocus {
    private var pending by mutableStateOf<Int?>(null)

    @Composable
    fun item(index: Int, count: Int, reveal: (Int) -> Unit): Modifier {
        if (LocalMobileUi.current) return Modifier
        val requester = remember { FocusRequester() }
        if (pending == index) LaunchedEffect(index) {
            requester.requestFocus()
            pending = null
        }
        return Modifier.focusRequester(requester).shelfKeys { delta ->
            val next = index + delta
            if (next in 0 until count) {
                pending = next
                reveal(next)
            }
        }
    }
}

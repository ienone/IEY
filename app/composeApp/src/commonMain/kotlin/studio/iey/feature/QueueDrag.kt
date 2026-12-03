package studio.iey.feature

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import studio.iey.navigation.PlayerState
import kotlin.math.abs

/** Coordinates are relative to the scrolling list, so the grabbed song stays under the pointer. */
internal class QueueDrag(private val list: LazyListState, private val player: PlayerState) {
    var active by mutableStateOf<Long?>(null)
        private set
    var settling by mutableStateOf<Long?>(null)
        private set
    private var release by mutableFloatStateOf(0f)
    private var center by mutableFloatStateOf(0f)
    private fun row(id: Long) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    fun at(y: Float): Long? = list.layoutInfo.visibleItemsInfo
        .firstOrNull { y >= it.offset && y < it.offset + it.size }?.key as? Long

    fun begin(id: Long) {
        settling = null
        val item = row(id) ?: return
        center = item.offset + item.size * .5f
        active = id
        player.draggingQueue = true
    }

    fun translation(id: Long): Float = when (id) {
        active -> row(id)?.let { center - it.offset - it.size * .5f } ?: 0f
        settling -> release
        else -> 0f
    }

    fun drag(delta: Float) {
        if (active == null) return
        center += delta
        reorder()
    }

    private fun reorder() {
        val id = active ?: return
        val current = row(id) ?: return
        val upcoming = player.pendingRows
        // A second pointer event can arrive before the list has placed a previously moved row.
        if (upcoming.getOrNull(current.index)?.key != id) return
        val target = list.layoutInfo.visibleItemsInfo.minByOrNull { abs(center - it.offset - it.size * .5f) } ?: return
        if (target.index == current.index || upcoming.getOrNull(target.index)?.key != target.key) return
        if (target.index == list.firstVisibleItemIndex || current.index == list.firstVisibleItemIndex)
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        player.moveQueuedSong(current.index, target.index)
    }

    fun edgeSpeed(zone: Float): Float {
        if (active == null) return 0f
        val top = list.layoutInfo.viewportStartOffset
        val bottom = list.layoutInfo.viewportEndOffset - list.layoutInfo.afterContentPadding
        return when {
            center < top + zone && list.canScrollBackward -> -((top + zone - center) / zone).coerceIn(0f, 1f)
            center > bottom - zone && list.canScrollForward -> ((center - bottom + zone) / zone).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    suspend fun scrollAtEdge(zone: Float, maxSpeed: Float) {
        var previous = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            val speed = edgeSpeed(zone) * maxSpeed
            if (speed == 0f) return
            val moved = list.scrollBy(speed * ((frame - previous) / 1e9f).coerceIn(0f, .04f))
            if (moved == 0f && !list.canScrollForward && !list.canScrollBackward) return
            reorder()
            previous = frame
        }
    }

    fun finish() {
        val id = active ?: return
        release = translation(id)
        settling = id
        active = null
        player.draggingQueue = false
    }

    suspend fun settle(spec: AnimationSpec<Float>) {
        val id = settling ?: return
        animate(release, 0f, animationSpec = spec) { value, _ -> if (settling == id) release = value }
        if (settling == id) settling = null
    }
}

/** The list owns the gesture even if an individual handle is recycled during edge scrolling. */
internal fun Modifier.queueSorting(sorting: QueueDrag, direction: LayoutDirection): Modifier = pointerInput(sorting, direction) {
    val handleWidth = 54.dp.toPx()
    try {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val end = if (direction == LayoutDirection.Ltr) size.width - down.position.x else down.position.x
            val id = if (end <= handleWidth) sorting.at(down.position.y) else null
            if (id != null) {
                var last = down.position.y
                var dragging = false
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (dragging) change.consume()
                        break
                    }
                    if (!dragging && abs(change.position.y - down.position.y) >= viewConfiguration.touchSlop) {
                        dragging = true
                        sorting.begin(id)
                    }
                    if (dragging) {
                        sorting.drag(change.position.y - last)
                        change.consume()
                        last = change.position.y
                    }
                }
                if (dragging) sorting.finish()
            }
        }
    } finally { sorting.finish() }
}

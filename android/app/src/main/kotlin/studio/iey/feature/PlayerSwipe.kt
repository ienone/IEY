package studio.iey.feature

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import studio.iey.navigation.PlayerState
import kotlin.math.sign

internal fun backPage(page: Int) = if (page == 2) 1 else 0

internal class PlayerSwipe(private val s: PlayerState, private val scope: CoroutineScope) {
    var page by mutableFloatStateOf(s.nav.phonePage.toFloat())
        private set
    var song by mutableFloatStateOf(0f)
        private set
    var preparedQueue by mutableStateOf(false)
    var deckBase = 0f
    var titleHeight = 0
    val deckHeight get() = deckBase + titleHeight
    private var seekPointer: PointerId? = null
    private var seekTime = -1L

    fun reserveSeek(down: PointerInputChange) {
        seekPointer = down.id
        seekTime = down.uptimeMillis
    }

    private var returning: Job? = null
    private var axis: Orientation? = null
    private var origin = 0f
    private var selection = 0
    private var pageAtPress = 0

    fun previewBack(from: Int, progress: Float) {
        returning?.cancel()
        axis = null
        song = 0f
        page = from + (backPage(from) - from) * progress.coerceIn(0f, 1f)
    }

    fun show(target: Int, immediate: Boolean) {
        if (axis == null && page == target.toFloat() && song == 0f && returning?.isActive != true) return
        returning?.cancel()
        axis = null
        song = 0f
        if (immediate || s.settings.reduced) page = target.toFloat()
        else settle(Orientation.Horizontal, target.toFloat(), 0f)
    }

    private fun settle(direction: Orientation, target: Float, speed: Float) {
        returning?.cancel()
        axis = direction
        returning = scope.launch {
            val initial = if (direction == Orientation.Vertical) song else page
            if (!s.settings.reduced && target != initial) {
                animate(initial, target, speed.coerceIn(-5f, 5f),
                    spring(dampingRatio = 1f, stiffness = 490f, visibilityThreshold = .001f)) { value, _ ->
                    if (direction == Orientation.Vertical) song = value.coerceIn(-1f, 1f)
                    else page = value.coerceIn(-1f, 2f)
                }
            }
            if (direction == Orientation.Vertical) {
                // Commit only after landing. An interrupted animation never advances audio.
                if (selection == s.selectionVersion && target != 0f && s.canSwipeTrack(target.toInt())) {
                    s.skip(target.toInt())
                }
                song = 0f
            } else {
                page = target
                s.nav.phonePage = target.toInt()
            }
            axis = null
        }
    }

    fun resetSong() {
        if (axis == Orientation.Vertical && selection != s.selectionVersion) {
            returning?.cancel()
            axis = null
            song = 0f
        }
    }

    suspend fun track(input: PointerInputScope) = with(input) {
        val slop = maxOf(viewConfiguration.touchSlop, 9.dp.toPx())
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A vertical drift starting on the seek bar must not switch songs,
            // even before the slider recognizer has decided to consume movement.
            if (down.id == seekPointer && down.uptimeMillis == seekTime) return@awaitEachGesture
            val tracker = SwipeVelocity(down)
            returning?.cancel()
            val held = if (song != 0f) Orientation.Vertical else if (page != s.nav.phonePage.toFloat()) Orientation.Horizontal else null
            val width = size.width.coerceAtLeast(1).toFloat()
            val height = deckHeight.takeIf { it > 0 } ?: size.height * .6f
            pageAtPress = s.nav.phonePage
            selection = s.selectionVersion
            var locked = held
            axis = held
            var moved = false
            var cancelled = false
            var velocity = Velocity.Zero
            origin = if (held == Orientation.Vertical) song else page
            while (true) {
                val event = awaitPointerEvent()
                val pointer = event.changes.singleOrNull()
                if (pointer == null || pointer.id != down.id || pointer.isConsumed ||
                    selection != s.selectionVersion || pageAtPress != s.nav.phonePage) {
                    cancelled = true
                    break
                }
                val travel = down.position - pointer.position
                if (!pointer.pressed) {
                    if (!moved) break
                    velocity = tracker.release(pointer)
                } else tracker.add(pointer)
                if (locked == null) {
                    val candidate = playerAxis(travel.x, travel.y, slop) ?: continue
                    if (candidate == Orientation.Vertical && (pageAtPress != 0 || down.position.y < 44.dp.toPx())) break
                    locked = candidate
                    axis = locked
                    origin = if (locked == Orientation.Vertical) song else page
                }
                if (!moved && travel.getDistance() < slop) continue
                moved = true
                pointer.consume()
                if (locked == Orientation.Horizontal) {
                    val low = maxOf(-1, pageAtPress - 1).toFloat()
                    val high = minOf(2, pageAtPress + 1).toFloat()
                    page = (origin + travel.x / width).coerceIn(low, high)
                } else {
                    val next = (origin + travel.y / height).coerceIn(-1f, 1f)
                    song = if (s.adjacent(next.sign.toInt()) == null) 0f else next
                }
                if (!pointer.pressed) break
            }
            val direction = locked ?: return@awaitEachGesture
            val vertical = direction == Orientation.Vertical
            val distance = if (vertical) height else width
            val value = if (vertical) song else page - pageAtPress
            val speed = -(if (vertical) velocity.y else velocity.x)
            val spec = if (vertical) SwipeSpec.Song else SwipeSpec.Page
            val travel = if (vertical) song - origin else page - origin
            val step = if (cancelled || !moved) 0 else spec.step(value, speed / density, travel * distance / density)
            val release = if (step == 0 && speed * value > 0f) 0f else speed / distance
            if (pageAtPress != s.nav.phonePage || selection != s.selectionVersion) {
                song = 0f
                page = s.nav.phonePage.toFloat()
                axis = null
            } else settle(direction, if (vertical) step.toFloat() else (pageAtPress + step).toFloat(), release)
        }
    }
}

internal fun Modifier.reserveSeek(swipe: PlayerSwipe?) = if (swipe == null) this else pointerInput(swipe) {
    awaitEachGesture {
        swipe.reserveSeek(awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial))
    }
}

internal fun Modifier.pageLayer(swipe: PlayerSwipe?, index: Int, width: Float) =
    if (swipe == null) this else graphicsLayer { translationX = (index - swipe.page) * width }

internal fun Modifier.playerPages(s: PlayerState, swipe: PlayerSwipe) = semantics {
    customActions = buildList {
        if (s.nav.phonePage != 0) add(CustomAccessibilityAction("查看封面") { s.nav.phonePage = 0; true })
        if (!s.nav.lyrics) add(CustomAccessibilityAction("查看歌词") { s.nav.phonePage = 1; true })
        add(CustomAccessibilityAction("待播队列") { s.nav.phonePage = -1; true })
        add(CustomAccessibilityAction("歌曲详情") { s.nav.phonePage = 2; true })
    }
}.pointerInput(swipe) { swipe.track(this) }

// This node stays at the window origin while the child stage follows the finger.
@Composable
internal fun Modifier.pullDownPlayer(enabled: Boolean, inset: Dp, change: (Float?) -> Unit): Modifier {
    val update by rememberUpdatedState(change)
    return if (!enabled) this else pointerInput(inset) {
        val edge = (inset + 48.dp).toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.y > edge) return@awaitEachGesture
            val tracker = SwipeVelocity(down)
            var dragging = false
            try {
                while (true) {
                    val pointer = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (pointer.id != down.id || pointer.isConsumed) break
                    val delta = pointer.position - down.position
                    if (!pointer.pressed) {
                        if (dragging) {
                            pointer.consume()
                            val speed = tracker.release(pointer).y / density
                            val close = SwipeSpec.Collapse.step(delta.y / size.height, speed, delta.y / density) > 0
                            dragging = false
                            update(if (close) 0f else 1f)
                        }
                        break
                    }
                    tracker.add(pointer)
                    if (!dragging) {
                        val direction = playerAxis(delta.x, delta.y, slop) ?: continue
                        if (direction != Orientation.Vertical || delta.y < 0f) break
                        dragging = true
                    }
                    pointer.consume()
                    update((1f - (delta.y - slop) / (size.height * .84f)).coerceIn(.001f, .999f))
                }
            } finally {
                if (dragging) update(null)
            }
        }
    }
}

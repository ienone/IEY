package studio.iey.feature

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private const val ActionThreshold = .40f

internal enum class SwipeAction(val label: String) {
    Remove("从队列移除"), PlayNext("下一首播放"), Hide("隐藏"), Read("标为已读")
}

// Touch and trackpad use the same displacement for both feedback and commit.
@Composable
internal fun RowSwipe(axis: RowWheelAxis, enabled: Boolean, shape: RoundedCornerShape, reduced: Boolean,
    towardStart: SwipeAction, towardEnd: SwipeAction?, modifier: Modifier = Modifier,
    onAction: (SwipeAction) -> Unit, row: @Composable () -> Unit) {
    if (!enabled) { row(); return }
    val reduceMotion by rememberUpdatedState(reduced)
    val latestAction by rememberUpdatedState(onAction)
    val endAction by rememberUpdatedState(towardEnd)
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val direction = if (rtl) -1f else 1f
    val owner = remember { Any() }
    var fraction by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }

    val armed by remember { thresholdStateOf { abs(fraction) >= ActionThreshold } }
    val progress by animateFloatAsState(if (armed) 1f else 0f,
        if (reduced) snap() else spring(dampingRatio = .88f, stiffness = 220f))
    val colors = MaterialTheme.colorScheme
    val path = remember { lazy(LazyThreadSafetyMode.NONE) { Path() } }
    val icon = remember { lazy(LazyThreadSafetyMode.NONE) { Path() } }

    fun move(to: Float) {
        fraction = to.coerceIn(-1f, if (endAction == null) 0f else 1f)
    }

    fun finish(commit: Boolean, wheel: Boolean = false) {
        settling?.cancel()
        settling = scope.launch {
            if (wheel) delay(170)
            val action = if (!commit || !armed) null else if (fraction < 0f) towardStart else endAction
            // Marking a message read leaves it in place. Return from the
            // release point instead of sliding it offscreen then snapping back.
            val target = if (action == null || action == SwipeAction.Read) 0f else fraction.sign
            if (!reduceMotion) animate(fraction, target,
                animationSpec = spring(dampingRatio = 1f, stiffness = 610f, visibilityThreshold = .001f)) { x, _ ->
                fraction = x
            }
            // Keep the pill in the outgoing frame while LazyColumn fades a
            // removed row. Undo creates a new row with zero displacement.
            fraction = if (target < 0f) -1f else 0f
            if (action != null) latestAction(action)
        }
    }

    val gestures = Modifier.pointerInput(axis, rtl) {
        val slop = maxOf(viewConfiguration.touchSlop, 9.dp.toPx())
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val width = size.width.coerceAtLeast(1).toFloat()
            var origin: Float? = null
            var released = false
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed) break
                if (!change.pressed) {
                    if (origin != null) {
                        change.consume()
                        released = true
                    }
                    break
                }
                val delta = change.position - down.position
                if (origin == null) {
                    when (playerAxis(delta.x, delta.y, slop)) {
                        null -> continue
                        Orientation.Vertical -> break
                        Orientation.Horizontal -> {
                            settling?.cancel()
                            origin = fraction
                        }
                    }
                }
                change.consume()
                move(origin + direction * delta.x / width)
            }
            if (origin != null) finish(released)
        }
    }.pointerInput(axis, rtl) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.firstOrNull() ?: continue
                if (change.isConsumed) continue
                val delta = change.scrollDelta
                if (axis.route(change.uptimeMillis, delta.x, delta.y, owner) { dx ->
                    move(fraction - direction * dx * 24.dp.toPx() / size.width.coerceAtLeast(1))
                    finish(true, wheel = true)
                }) change.consume()
            }
        }
    }

    Box(modifier.then(gestures).clip(shape).drawBehind {
        if (fraction == 0f) return@drawBehind
        val action = if (fraction < 0f) towardStart else towardEnd ?: return@drawBehind
        val start = (fraction < 0f) == rtl
        val width = size.width * abs(fraction) - 5.dp.toPx()
        if (width <= 0f) return@drawBehind
        val left = if (start) 0f else size.width - width
        val pill = Rect(left, 0f, left + width, size.height)
        val radius = CornerRadius(pill.size.minDimension / 2f)
        val tint = progress.coerceIn(0f, 1f)
        val accent = when (action) {
            SwipeAction.Remove -> colors.error
            SwipeAction.Hide -> colors.tertiary
            else -> colors.primary
        }
        val color = lerp(accent, colors.surface, .16f * (1f - tint))
        val ink = when (action) {
            SwipeAction.Remove -> colors.onError
            SwipeAction.Hide -> colors.onTertiary
            else -> colors.onPrimary
        }
        drawRoundRect(color, pill.topLeft, pill.size, radius)
        // At the edge reveal a slice of the full-size icon, never a stretched glyph.
        val center = maxOf(size.height, width) / 2f
        val x = if (start) center else size.width - center
        val lift = if (reduced) 0f else 4f * tint * (1f - tint)
        fun drawAction() = translate(x, size.height / 2f) {
            scale(1.dp.toPx(), 1.dp.toPx(), Offset.Zero) {
                when (action) {
                    SwipeAction.Remove -> trash(ink, lift)
                    SwipeAction.PlayNext -> next(ink, lift, direction, icon.value)
                    SwipeAction.Hide -> hiddenEye(ink, color, lift, icon.value)
                    SwipeAction.Read -> readChecks(ink, lift)
                }
            }
        }
        if (width < size.height) {
            val mask = path.value
            mask.reset()
            mask.addRoundRect(RoundRect(pill, radius))
            clipPath(mask) { drawAction() }
        } else drawAction()
    }) {
        Box(Modifier.graphicsLayer { translationX = direction * fraction * size.width }.semantics {
            customActions = listOfNotNull(towardStart, towardEnd).map { action ->
                CustomAccessibilityAction(action.label) { latestAction(action); true }
            }
        }) { row() }
    }
}

private fun DrawScope.hiddenEye(ink: Color, background: Color, lift: Float, eye: Path) {
    val height = 9f - 4f * lift
    eye.reset()
    eye.moveTo(-10f, 0f)
    eye.cubicTo(-5f, -height, 5f, -height, 10f, 0f)
    eye.cubicTo(5f, height, -5f, height, -10f, 0f)
    eye.close()
    drawPath(eye, ink, style = Stroke(2f, join = StrokeJoin.Round))
    drawCircle(ink, 2.8f, Offset.Zero)
    val end = Offset(8f, 8f)
    drawLine(background, -end, end, 5.5f, StrokeCap.Round)
    drawLine(ink, -end, end, 2f, StrokeCap.Round)
}

private fun DrawScope.readChecks(ink: Color, lift: Float) {
    fun checkAt(x: Float) {
        val joint = Offset(x, 5f)
        drawLine(ink, Offset(x - 4f, 1f), joint, 2.2f, StrokeCap.Round)
        drawLine(ink, joint, Offset(x + 9f, -5f), 2.2f, StrokeCap.Round)
    }
    checkAt(-6f - lift)
    checkAt(1f + lift)
}

private fun DrawScope.trash(ink: Color, lift: Float) {
    translate(top = 2f * lift) {
        drawRoundRect(ink, Offset(-6f, -4f), Size(12f, 13f), CornerRadius(2f), style = Stroke(2f))
        drawLine(ink, Offset(-2f, -1f), Offset(-2f, 5f), 1.7f, StrokeCap.Round)
        drawLine(ink, Offset(2f, -1f), Offset(2f, 5f), 1.7f, StrokeCap.Round)
    }
    translate(top = -4f * lift) {
        rotate(-16f * lift, Offset(0f, -7f)) {
            drawLine(ink, Offset(-8f, -7f), Offset(8f, -7f), 2f, StrokeCap.Round)
            drawLine(ink, Offset(-2.5f, -9f), Offset(2.5f, -9f), 2f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.next(ink: Color, lift: Float, direction: Float, triangle: Path) {
    scale(direction, 1f, Offset.Zero) {
        translate(left = -5f * lift) {
            triangle.reset()
            triangle.moveTo(-7f, -7f)
            triangle.lineTo(3f, 0f)
            triangle.lineTo(-7f, 7f)
            triangle.close()
            drawPath(triangle, ink, style = Stroke(2.3f, join = StrokeJoin.Round))
        }
        drawLine(ink, Offset(7f + 2f * lift, -7f), Offset(7f + 2f * lift, 7f), 2.5f, StrokeCap.Round)
    }
}

// Trackpads send diagonal deltas and momentum across several rows. Choose one
// axis for the burst, and keep a horizontal gesture on the row where it began.
internal class RowWheelAxis {
    private var last = Long.MIN_VALUE
    private var horizontal = false
    private var owner: Any? = null

    fun route(time: Long, x: Float, y: Float, row: Any, move: (Float) -> Unit): Boolean {
        if (time < last || last == Long.MIN_VALUE || time - last > 170L) {
            horizontal = abs(x) > abs(y) * 1.35f
            owner = if (horizontal) row else null
        }
        last = time
        if (horizontal && owner === row) move(x)
        return horizontal
    }
}

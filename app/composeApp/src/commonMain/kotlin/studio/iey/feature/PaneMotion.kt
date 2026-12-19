package studio.iey.feature

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import studio.iey.navigation.*

internal class SheetPull : NestedScrollConnection {
    var height = 0f
    var offset by mutableFloatStateOf(0f)
        private set
    var threshold = 0f
    var dismiss: () -> Unit = {}
    fun move(dy: Float): Float {
        val old = offset
        offset = (old + dy).coerceIn(0f, height)
        return offset - old
    }
    fun release(speed: Float) {
        if (offset > 0 && (speed > threshold || (speed > -threshold && offset > height * .22f))) dismiss()
        offset = 0f
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (offset > 0f && source == NestedScrollSource.UserInput) Offset(0f, move(available.y)) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y > 0f) Offset(0f, move(available.y)) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (offset == 0f) return Velocity.Zero
        release(available.y)
        return Velocity(0f, available.y)
    }
}

@Composable
internal fun Modifier.pullSheet(pull: SheetPull, close: () -> Unit): Modifier {
    val threshold = with(LocalDensity.current) { 880.dp.toPx() }
    SideEffect {
        pull.threshold = threshold
        pull.dismiss = close
    }
    return onSizeChanged { pull.height = it.height.toFloat() }
        .nestedScroll(pull)
        .draggable(rememberDraggableState { pull.move(it) }, Orientation.Vertical,
            onDragStopped = { pull.release(it) })
}

// Reveal at the measured pill bounds, keeping text and covers at their natural aspect ratio.
private class RoomOutline(val start: Rect, val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val remaining = 1f - progress
        val widthFactor = remaining * remaining
        val rect = Rect(start.left * widthFactor, 0f,
            size.width - (size.width - start.right) * widthFactor,
            start.height + (size.height - start.height) * progress)
        val top = CornerRadius(start.height / 2 * remaining + with(density) { 28.dp.toPx() } * progress)
        val bottom = CornerRadius(start.height / 2 * remaining)
        return Outline.Rounded(RoundRect(rect, top, top, bottom, bottom))
    }
}

@Composable
internal fun Modifier.roomReveal(motion: PanelMotion, start: Rect, pull: SheetPull, surface: Color): Modifier {
    val inset = WindowInsets.statusBars.getTop(LocalDensity.current)
    var sliding by remember(pull) { mutableStateOf(false) }
    val atRest by remember(motion, pull) { derivedStateOf { motion.fraction == 1f && pull.offset == 0f } }
    if (pull.offset > 0f && !sliding) SideEffect { sliding = true }
    else if (atRest && sliding) SideEffect { sliding = false }
    return graphicsLayer {
        val p = motion.fraction
        if (sliding || pull.offset > 0f) {
            translationY = size.height * (1f - p)
            shape = listeningPanelShape(true)
        } else {
            alpha = (p * 5f).coerceAtMost(1f)
            translationY = (start.top - inset - 42.dp.toPx()) * (1f - p)
            shape = if (p == 1f) listeningPanelShape(true) else RoomOutline(start, p)
        }
        clip = true
    }.drawWithContent {
        drawContent()
        if (!sliding && motion.fraction < .5f) drawRect(surface, alpha = 1f - 2f * motion.fraction)
    }
}

internal fun Modifier.inboxReveal(motion: PanelMotion, origin: Offset?, reduced: Boolean) = graphicsLayer {
    val p = motion.fraction
    if (reduced) {
        alpha = p
    } else {
        val start = origin ?: Offset(size.width - 32.dp.toPx(), 52.dp.toPx())
        val base = (48.dp.toPx() / size.width.coerceAtLeast(1f)).coerceAtMost(1f)
        transformOrigin = TransformOrigin.Center
        scaleX = base + (1f - base) * p
        val baseHeight = (48.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(1f)
        scaleY = baseHeight + (1f - baseHeight) * p
        translationX = (start.x - size.width / 2f) * (1f - p)
        translationY = (start.y - size.height / 2f) * (1f - p)
        alpha = (p * 4f).coerceAtMost(1f)
        shape = RoundedCornerShape((50 * (1f - p) * (1f - p)).toInt())
        clip = p < 1f
    }
}

// Sample only on click. Scrolling does not write snapshot state or recompose the list.
internal class RowReveal {
    var host: LayoutCoordinates? = null
    var start by mutableStateOf<Rect?>(null)
        private set

    fun clear() { start = null }

    fun capture(row: LayoutCoordinates?) {
        val box = host
        start = if (box?.isAttached == true && row?.isAttached == true) {
            box.localBoundingBoxOf(row).takeUnless { it.isEmpty }?.let {
                Rect(it.left / box.size.width, it.top / box.size.height,
                    it.right / box.size.width, it.bottom / box.size.height)
            }
        } else null
    }
}

internal class ListRowBounds {
    var coordinates: LayoutCoordinates? = null
    val modifier = Modifier.onGloballyPositioned { coordinates = it }
}

private class RowWindow(val start: Rect, val progress: Float, val preview: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val remaining = 1f - progress
        val horizontal = remaining * remaining
        val window = Rect(size.width * start.left * horizontal, 0f,
            size.width * (1f - (1f - start.right) * horizontal),
            size.height * (progress + start.height * remaining))
        val radius = with(density) { 20.dp.toPx() } * (remaining * 3f + preview).coerceAtMost(1f)
        return Outline.Rounded(RoundRect(window, CornerRadius(radius)))
    }
}

// Expand the clip from the selected row. Text and images keep their natural size.
// Predictive back first insets the detail, then collapses it on commit.
private fun Modifier.fromRow(start: Rect, position: State<Float>, preview: State<Float>, surface: Color) =
    graphicsLayer {
        val p = position.value
        val drag = preview.value
        translationY = size.height * start.top * (1f - p)
        scaleX = 1f - drag * .09f
        scaleY = scaleX
        alpha = (p * 6f).coerceAtMost(1f)
        clip = p < 1f || drag > 0f
        if (clip) shape = RowWindow(start, p, drag)
    }.drawWithContent {
        drawContent()
        val mask = (1f - (position.value - .22f) / .56f).coerceIn(0f, 1f)
        if (mask > 0f) drawRect(surface, alpha = mask)
    }

@Composable
internal fun <T : Any> PaneStack(
    selected: T?, back: Float?, reduced: Boolean, modifier: Modifier, reveal: RowReveal? = null,
    surface: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    main: @Composable () -> Unit, detail: @Composable (T) -> Unit,
) {
    var last by remember { mutableStateOf(selected) }
    val start = reveal?.start
    val drag = back.takeIf { !reduced && selected != null }
    val spec = when {
        reduced -> snap<Float>()
        start == null -> MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
        else -> tween(270, easing = CubicBezierEasing(.26f, 0f, .18f, 1f))
    }
    val position = interactiveFraction(if (selected != null) 1f else 0f,
        if (start == null) drag?.let { 1f - it } else null, spec)
    val preview = if (start != null) interactiveFraction(0f, drag, spec) else null
    val showMain by remember(preview) { derivedStateOf { position.value < 1f || (preview?.value ?: 0f) > 0f } }
    val visible by remember { derivedStateOf { position.value > 0f } }
    // Observe visibility in composition so the outgoing list is disposed on
    // the last animation frame, even when the parent has nothing to redraw.
    if (selected != null || !visible) SideEffect {
        last = selected
        if (selected == null) reveal?.clear()
    }
    val host = if (reveal == null) modifier else modifier.onGloballyPositioned { reveal.host = it }
    Box(host.clipToBounds()) {
        if (showMain) {
            val list = if (start == null) Modifier.graphicsLayer { translationX = -size.width * position.value }
                else Modifier.behindPanel(selected != null)
            Box(Modifier.fillMaxSize().then(list)) { main() }
        }
        (selected ?: last?.takeIf { visible })?.let { item ->
            if (start != null && preview != null) {
                val mask = androidx.compose.ui.graphics.lerp(surface, MaterialTheme.colorScheme.surfaceContainerHighest, .55f)
                Surface(Modifier.fillMaxSize().fromRow(start, position, preview, mask), color = surface) {
                    detail(item)
                }
            } else {
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (1f - position.value) }) { detail(item) }
            }
        }
    }
}

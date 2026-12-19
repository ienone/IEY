package studio.iey.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import studio.iey.theme.motionEnabled
import studio.iey.theme.LocalMotionClock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

@Composable
internal fun textAnimationContext(): CoroutineContext =
    if (LocalMobileUi.current) LocalMotionClock.current?.textFrames ?: EmptyCoroutineContext
    else EmptyCoroutineContext

private val LocalTurn = compositionLocalOf<Mutex?> { null }

// A title and its credits take turns, including when only the credits overflow.
@Composable
internal fun MarqueeGroup(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTurn provides remember { Mutex() }, content = content)
}

@Composable
internal fun MovingLabel(
    value: String, style: TextStyle = MaterialTheme.typography.bodyMedium,
    muted: Boolean = false, modifier: Modifier = Modifier, color: Color? = null,
    maxLines: Int = 1, minLines: Int = 1, auto: Boolean = true, enabled: Boolean = true,
) {
    val ink = color ?: if (muted) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current
    val allowed = enabled && (auto || !LocalMobileUi.current) && motionEnabled
    val hover = if (allowed && !auto) remember { MutableInteractionSource() } else null
    val active = allowed && (hover == null || hover.collectIsHoveredAsState().value)
    var clipped by remember { mutableStateOf(false) }
    var effect = if (hover == null) Modifier else Modifier.hoverable(hover)
    if (active && clipped && studio.iey.theme.LocalVisualActivity.current &&
        rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
        effect = effect.movingLine(value, LocalTextStyle.current.merge(style), ink)
    }
    // Keep the original measured lines, hit area and accessible text even while moving.
    Text(value, modifier.then(effect), style = style, color = ink, minLines = minLines, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, onTextLayout = if (!active) null else { layout ->
            clipped = layout.hasVisualOverflow || (layout.lineCount > 0 && layout.isLineEllipsized(layout.lineCount - 1))
        })
}

@Composable
private fun Modifier.movingLine(value: String, style: TextStyle, ink: Color): Modifier {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val line = measurer.measure(value.replace('\n', ' '), style, softWrap = false, maxLines = 1)
    val density = LocalDensity.current
    val distance = line.size.width + with(density) { 36.dp.toPx() }
    val duration = (distance / with(density) { 32.dp.toPx() } * 1000).toInt().coerceAtLeast(1)
    val turn = LocalTurn.current ?: remember { Mutex() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Restart the reading pause when a row moves during scrolling or a header collapses.
    val offset = remember(value, distance, origin) { Animatable(0f) }
    val frames = textAnimationContext()
    LaunchedEffect(offset, turn, duration, frames) {
        withContext(frames) {
            while (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) turn.withLock {
                offset.animateTo(distance, tween(duration, delayMillis = 1500, easing = LinearEasing))
                offset.snapTo(0f)
            }
        }
    }
    return onGloballyPositioned { origin = it.positionInRoot() }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val edge = minOf(10.dp.toPx() / size.width.coerceAtLeast(1f), .15f)
            val mask = Brush.horizontalGradient(0f to Color.Transparent, edge to Color.Black,
                1f - edge to Color.Black, 1f to Color.Transparent)
            val transition = 6.dp.toPx()
            onDrawWithContent {
                val x = offset.value
                if (x == 0f) drawContent() else {
                    // Blend between the wrapped preview and the moving line without resizing the row.
                    val alpha = (minOf(x, distance - x) / transition).coerceIn(0f, 1f)
                    if (alpha < 1f) {
                        drawContent()
                        drawRect(Color.Black, alpha = 1f - alpha, blendMode = BlendMode.DstIn)
                    }
                    val y = (size.height - line.size.height) / 2f
                    drawText(line, ink, Offset(-x, y), alpha = alpha)
                    if (distance - x < size.width) drawText(line, ink, Offset(distance - x, y), alpha = alpha)
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            }
        }
}

@Composable
internal fun HoverLabel(
    value: String, style: TextStyle = MaterialTheme.typography.bodyMedium, muted: Boolean = false,
    modifier: Modifier = Modifier, color: Color? = null, maxLines: Int = 1,
) = MovingLabel(value, style, muted, modifier, color, maxLines, auto = false)

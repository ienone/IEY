package studio.iey.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import studio.iey.theme.AmbientPalette
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.iey.navigation.PlayerState
import kotlin.math.roundToInt

private class HintStripState { var inside = false }
private val LocalHintStrip = staticCompositionLocalOf<HintStripState?> { null }

private class HoverTarget(val strip: HintStripState? = null, val sleeve: Sleeve? = null, var coordinates: LayoutCoordinates? = null) {
    fun bounds(): Rect? = coordinates?.takeIf { it.isAttached }?.let {
        Rect(it.positionInWindow(), it.size.toSize())
    }
}

private class HoverMotion(val scope: CoroutineScope, val reduced: Boolean, val tooltip: Boolean) {
    val frame = Animatable(Rect.Zero, Rect.VectorConverter)
    var visible by mutableStateOf(false)
    var label by mutableStateOf("")
    var target by mutableStateOf<HoverTarget?>(null)
    private var destination = Rect.Zero
    private var movement: Job? = null
    private var hide: Job? = null
    private var reveal: Job? = null

    fun enter(item: HoverTarget, text: String) {
        hide?.cancel()
        label = text
        target = item
        position(item)
        if (!visible && reveal?.isActive != true) reveal = scope.launch {
            if (tooltip) delay(200)
            visible = true
        }
    }

    fun position(item: HoverTarget) {
        if (target !== item) return
        val bounds = item.bounds() ?: return
        if (destination == bounds && visible) return
        destination = bounds
        movement?.cancel()
        movement = scope.launch {
            if (!visible || reduced) frame.snapTo(bounds)
            else frame.animateTo(bounds, tween(if (tooltip) 190 else 145))
        }
    }

    fun leave(item: HoverTarget, disposed: Boolean = false) {
        if (target !== item) return
        reveal?.cancel()
        hide?.cancel()
        hide = scope.launch {
            if (!disposed && tooltip && visible && item.strip?.inside == true) return@launch
            if (!disposed && !reduced) delay(if (tooltip) 100 else 50)
            visible = false
            target = null
        }
    }
}

private class HoverSurface(val player: PlayerState, val hints: HoverMotion)
private val LocalHover = staticCompositionLocalOf<HoverSurface?> { null }
private val LocalRowMotion = staticCompositionLocalOf<HoverMotion?> { null }

@Composable
internal fun HoverRowGroup(content: @Composable () -> Unit) {
    val player = LocalHover.current?.player
    val scope = rememberCoroutineScope()
    val motion = remember(scope, player?.reduced) { HoverMotion(scope, player?.reduced == true, false) }
    CompositionLocalProvider(LocalRowMotion provides motion, content = content)
}

@Composable
internal fun HoverHost(s: PlayerState, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val surface = remember(s, s.reduced) { HoverSurface(s, HoverMotion(scope, s.reduced, true)) }
    CompositionLocalProvider(LocalHover provides surface) {
        content()
        val hints = surface.hints
        if (hints.visible) {
            val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
            val provider = remember(hints, gap) {
                object : PopupPositionProvider {
                    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                        layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                        val rect = hints.frame.value
                        val x = (rect.center.x - popupContentSize.width / 2).roundToInt()
                        val above = rect.top.roundToInt() - gap - popupContentSize.height
                        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                            if (above >= 0) above else rect.bottom.roundToInt() + gap)
                    }
                }
            }
            Popup(popupPositionProvider = provider) {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                    Text(hints.label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun Modifier.trackHover(item: HoverTarget, motion: HoverMotion, label: () -> String): Modifier =
    onGloballyPositioned { item.coordinates = it; motion.position(item) }
        .pointerInput(item, motion) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.none { it.type == PointerType.Mouse || it.type == PointerType.Stylus }) continue
                    when (event.type) {
                        PointerEventType.Enter -> motion.enter(item, label())
                        PointerEventType.Exit -> motion.leave(item)
                    }
                }
            }
        }

@Composable
internal fun artRipple(sleeve: Sleeve?) = ripple(color = sleeve?.let { LocalHover.current?.player?.artworkPalette(it)?.c0 }
    ?: MaterialTheme.colorScheme.primary)

@Composable
internal fun Modifier.artClickable(sleeve: Sleeve?, enabled: Boolean = true,
    onClickLabel: String? = null, onClick: () -> Unit): Modifier =
    clickable(enabled = enabled, role = Role.Button, interactionSource = null, indication = artRipple(sleeve),
        onClickLabel = onClickLabel, onClick = onClick)

internal fun Modifier.artHover(sleeve: Sleeve, hovered: Boolean = false): Modifier = composed {
    val host = LocalHover.current ?: return@composed this
    val motion = LocalRowMotion.current
    val fallback = MaterialTheme.colorScheme.primary
    if (motion == null) {
        return@composed drawWithContent {
            drawContent()
            if (hovered) drawRect(host.player.artworkPalette(sleeve).c0.copy(alpha = .12f))
        }
    }
    val item = remember(sleeve) { HoverTarget(sleeve = sleeve) }
    DisposableEffect(item, motion) { onDispose { motion.leave(item, disposed = true) } }
    trackHover(item, motion) { "" }.drawWithContent {
        drawContent()
        if (motion.visible) {
            val origin = item.bounds()?.topLeft ?: return@drawWithContent
            val frame = motion.frame.value.translate(-origin)
            if (frame.overlaps(Rect(Offset.Zero, size))) clipRect {
                val tint = motion.target?.sleeve?.let { host.player.artworkPalette(it).c0 } ?: fallback
                drawRect(tint.copy(alpha = .15f), frame.topLeft, frame.size)
            }
        }
    }
}

@Composable
internal fun listPalette(sleeve: Sleeve): ((AmbientPalette) -> Unit)? {
    val player = LocalHover.current?.player ?: return null
    return { player.cacheTrackPalette(sleeve, it) }
}

@Composable
internal fun HintStrip(content: @Composable () -> Unit) {
    val motion = LocalHover.current?.hints
    val strip = remember { HintStripState() }
    CompositionLocalProvider(LocalHintStrip provides strip) {
        Box(Modifier.pointerInput(strip, motion) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Enter -> strip.inside = true
                        PointerEventType.Exit -> {
                            strip.inside = false
                            motion?.target?.takeIf { it.strip === strip }?.let { motion.leave(it) }
                        }
                    }
                }
            }
        }) { content() }
    }
}

@Composable
internal fun HoverHint(label: String, content: @Composable (Boolean) -> Unit) {
    val motion = LocalHover.current?.hints
    if (motion == null) { content(false); return }
    val strip = LocalHintStrip.current
    val item = remember(strip) { HoverTarget(strip) }
    SideEffect { if (motion.target === item) motion.label = label }
    DisposableEffect(item, motion) { onDispose { motion.leave(item, disposed = true) } }
    val currentLabel by rememberUpdatedState(label)
    Box(Modifier.trackHover(item, motion) { currentLabel }) { content(motion.visible) }
}

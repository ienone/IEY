@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import studio.iey.theme.playbackScheme
import studio.iey.theme.selectionSurface
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay
import studio.iey.data.LocalIeyRepository
import studio.iey.navigation.PlayerState

private class HoverSurface(val player: PlayerState) {
    var requested by mutableStateOf<Sleeve?>(null)
    fun matches(sleeve: Sleeve) = requested?.let { it.id == sleeve.id && it.sampleKey == sleeve.sampleKey } == true
}

internal val LocalListSampler = staticCompositionLocalOf<((coil3.Image) -> Painter?)?> { null }

@Composable
internal fun listPlayer() = LocalHover.current?.player

@Composable
internal fun needsListSample(sleeve: Sleeve): Boolean {
    val host = LocalHover.current ?: return false
    return remember(host, sleeve) {
        derivedStateOf { host.matches(sleeve) && host.player.trackPalette(sleeve) == null }
    }.value
}
private val LocalHover = staticCompositionLocalOf<HoverSurface?> { null }

@Composable
internal fun HoverHost(s: PlayerState, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHover provides remember(s) { HoverSurface(s) }, content = content)
}

@Composable
internal fun interactionColor(player: PlayerState?, sleeve: Sleeve?): Color {
    if (player != null && sleeve != null) {
        val seed by remember(player, sleeve) {
            derivedStateOf(structuralEqualityPolicy()) { player.trackPalette(sleeve)?.c0 }
        }
        seed?.let { return it }
        if (player.repository === LocalIeyRepository) return sleeve.palette.c0
    }
    return MaterialTheme.colorScheme.primary
}

@Composable
internal fun currentSongColor(): Color =
    playbackScheme.let { selectionSurface(it.surfaceContainer, it.primary) }

@Composable
internal fun artRipple(sleeve: Sleeve?) = ripple(color = interactionColor(listPlayer(), sleeve))

@Composable
internal fun Modifier.artClickable(sleeve: Sleeve?, enabled: Boolean = true,
    onClickLabel: String? = null, interactions: MutableInteractionSource? = null, onClick: () -> Unit): Modifier {
    val source = interactions ?: remember { MutableInteractionSource() }
    return (if (enabled && sleeve != null) artHover(sleeve) else this)
        .clickable(enabled = enabled, role = Role.Button,
            interactionSource = if (sleeve == null) source else rememberWithoutHoverIndication(source),
            indication = artRipple(sleeve), onClickLabel = onClickLabel, onClick = onClick)
}

@Composable
internal fun Modifier.artCombinedClickable(sleeve: Sleeve, onLongClick: () -> Unit,
    onClickLabel: String? = null, onClick: () -> Unit): Modifier {
    val source = rememberWithoutHoverIndication(remember { MutableInteractionSource() })
    return artHover(sleeve).combinedClickable(interactionSource = source, indication = artRipple(sleeve),
        role = Role.Button, onClickLabel = onClickLabel, onLongClick = onLongClick,
        onLongClickLabel = "歌曲操作", onClick = onClick)
}

// A list can have hundreds of covers. Only keep animation state for active
// rows and their exit transitions. Reversals continue from the current value.
@Composable
internal fun rowProgress(active: Boolean, spec: AnimationSpec<Float>): State<Float>? {
    var motion by remember { mutableStateOf(if (active) Animatable(1f) else null) }
    if (active || motion != null) {
        LaunchedEffect(active, spec) {
            val value = motion ?: Animatable(0f).also { motion = it }
            value.animateTo(if (active) 1f else 0f, spec)
            if (!active) motion = null
        }
    }
    return motion?.asState()
}

@Composable
internal fun Modifier.artHover(sleeve: Sleeve): Modifier {
    val host = LocalHover.current ?: return this
    val ink = MaterialTheme.colorScheme.onSurface
    var hovered by remember(sleeve) { mutableStateOf(false) }
    val strength = rowProgress(hovered, tween(if (host.player.reduced) 0 else if (hovered) 85 else 55))
    return pointerInput(host, sleeve) {
        awaitPointerEventScope {
            var down: Offset? = null
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                if (change.type == PointerType.Touch) {
                    hovered = false
                    if (event.type == PointerEventType.Press) down = change.position
                    val start = down ?: continue
                    if (event.changes.size != 1 || (change.position - start).getDistance() > viewConfiguration.touchSlop)
                        down = null
                    if (event.type == PointerEventType.Release) {
                        if (down != null) host.requested = sleeve
                        down = null
                    }
                } else when (event.type) {
                    PointerEventType.Enter -> {
                        hovered = true
                        host.requested = sleeve
                    }
                    PointerEventType.Exit -> {
                        hovered = false
                        if (host.matches(sleeve)) host.requested = null
                    }
                }
            }
        }
    }.drawWithContent {
        drawContent()
        val alpha = strength?.value ?: 0f
        if (alpha > 0f) drawRect(ink.copy(alpha = alpha * .08f))
    }
}

internal val LocalMenuOpen = compositionLocalOf { false }

@Composable
internal fun ControlHint(label: String, content: @Composable () -> Unit) {
    val position = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above)
    if (LocalMobileUi.current) {
        TooltipBox(positionProvider = position, tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(), content = content)
        return
    }

    val input = LocalInputModeManager.current
    var hovering by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.onFocusChanged { focused = it.hasFocus }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                when (awaitPointerEvent(PointerEventPass.Initial).type) {
                    PointerEventType.Enter -> hovering = true
                    PointerEventType.Exit, PointerEventType.Press -> hovering = false
                }
            }
        }
    }) {
        content()
        if (!LocalMenuOpen.current && (hovering || (focused && input.inputMode == InputMode.Keyboard))) {
            var visible by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(550)
                visible = true
            }
            if (visible) Popup(popupPositionProvider = position) {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                    Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

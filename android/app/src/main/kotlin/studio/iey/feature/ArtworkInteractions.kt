@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import studio.iey.theme.playbackScheme
import studio.iey.theme.selectionSurface
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.Role
import studio.iey.navigation.PlayerState

private class ArtworkSampling(val player: PlayerState) {
    var requested by mutableStateOf<Sleeve?>(null)
    fun matches(sleeve: Sleeve) = requested?.let { it.id == sleeve.id && it.sampleKey == sleeve.sampleKey } == true
}

internal val LocalListSampler = staticCompositionLocalOf<((coil3.Image) -> Painter?)?> { null }

@Composable
internal fun listPlayer() = LocalArtworkSampling.current?.player

@Composable
internal fun needsListSample(sleeve: Sleeve): Boolean {
    val host = LocalArtworkSampling.current ?: return false
    return remember(host, sleeve) {
        derivedStateOf { host.matches(sleeve) && host.player.trackPalette(sleeve) == null }
    }.value
}
private val LocalArtworkSampling = staticCompositionLocalOf<ArtworkSampling?> { null }

@Composable
internal fun ArtworkSamplingHost(s: PlayerState, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalArtworkSampling provides remember(s) { ArtworkSampling(s) }, content = content)
}

@Composable
internal fun interactionColor(player: PlayerState?, sleeve: Sleeve?): Color {
    if (player != null && sleeve != null) {
        val seed by remember(player, sleeve) {
            derivedStateOf(structuralEqualityPolicy()) { player.trackPalette(sleeve)?.c0 }
        }
        seed?.let { return it }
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
    return (if (enabled && sleeve != null) sampleOnTap(sleeve) else this)
        .clickable(enabled = enabled, role = Role.Button,
            interactionSource = source,
            indication = artRipple(sleeve), onClickLabel = onClickLabel, onClick = onClick)
}

@Composable
internal fun Modifier.artCombinedClickable(sleeve: Sleeve, onLongClick: () -> Unit,
    onClickLabel: String? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return sampleOnTap(sleeve).combinedClickable(interactionSource = source, indication = artRipple(sleeve),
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
internal fun Modifier.sampleOnTap(sleeve: Sleeve): Modifier {
    val host = LocalArtworkSampling.current ?: return this
    return pointerInput(host, sleeve) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (change.id != down.id || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                if (!change.pressed) {
                    host.requested = sleeve
                    break
                }
            }
        }
    }
}

@Composable
internal fun ControlHint(label: String, content: @Composable () -> Unit) {
    val position = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above)
    TooltipBox(positionProvider = position, tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(), content = content)
}

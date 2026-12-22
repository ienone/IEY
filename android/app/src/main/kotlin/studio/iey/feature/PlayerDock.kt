@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.*

internal fun compactTabsHeight(fontScale: Float) = 64.dp + 20.dp * (fontScale - 1f).coerceAtLeast(0f)

internal class PlayerDockLayout(private val compact: Boolean, collapseProgress: Float, fontScale: Float = 1f) {
    val height = (if (compact) 56.dp else 74.dp) + 36.dp * (fontScale - 1f).coerceAtLeast(0f)
    private val tabsHeight = compactTabsHeight(fontScale)
    val tabsVisibleHeight = tabsHeight * (1f - collapseProgress)
    val bottom = if (compact) lerp(tabsHeight + 4.dp, 8.dp, collapseProgress) else 12.dp
    val sideInset = lerp(8.dp, 16.dp, collapseProgress)
    val corner = if (compact) lerp(16.dp, 28.dp, collapseProgress) else 32.dp

    fun width(viewport: Dp) = if (compact) viewport - sideInset * 2 else minOf(viewport - 24.dp, 1024.dp)

    fun contentBottom(hasTrack: Boolean) =
        when {
            hasTrack -> bottom + height + if (compact) 4.dp else 12.dp
            compact -> tabsVisibleHeight
            else -> 0.dp
        }
}

internal class MiniSwipe {
    var offset by mutableFloatStateOf(0f)
    var entering by mutableStateOf(false)

    suspend fun track(input: PointerInputScope, s: PlayerState, release: AnimationSpec<Float>) = with(input) {
        coroutineScope {
            val hintWidth = 54.dp.toPx()
            var settling: Job? = null
            fun settle(direction: Int, version: Int) {
                if (direction != 0 && version == s.selectionVersion && s.canSwipeTrack(direction)) {
                    s.skip(direction)
                    entering = version != s.selectionVersion
                    if (entering) offset = direction * hintWidth
                }
                if (s.settings.reduced) {
                    offset = 0f
                    entering = false
                } else settling = launch {
                    val start = offset
                    animate(start, 0f, animationSpec = release) { x, _ ->
                        offset = x.coerceIn(min(start, 0f), max(start, 0f))
                    }
                    entering = false
                }
            }
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val version = s.selectionVersion
                    val tracker = SwipeVelocity(down)
                    var dragging = false
                    var step = 0
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.isConsumed || change.id != down.id || version != s.selectionVersion) break
                        val travel = change.position - down.position
                        if (!change.pressed) {
                            if (dragging) {
                                change.consume()
                                val speed = tracker.release(change).x / density
                                step = -SwipeSpec.Dock.step(travel.x / hintWidth, speed, travel.x / density)
                            }
                            break
                        }
                        tracker.add(change)
                        // Leave taps and vertical motion to the dock's expand gesture.
                        if (!dragging) {
                            val axis = playerAxis(travel.x, travel.y, viewConfiguration.touchSlop) ?: continue
                            if (axis != Orientation.Horizontal) break
                            settling?.cancel()
                            entering = false
                            dragging = true
                        }
                        change.consume()
                        // Keep the hint in view even on a long pull.
                        val distance = abs(travel.x)
                        val extra = (distance - hintWidth).coerceAtLeast(0f)
                        offset = if (!s.canSwipeTrack(-travel.x.sign.toInt())) 0f
                            else travel.x.sign * (min(distance, hintWidth) + hintWidth * extra / (hintWidth + extra))
                    }
                    if (dragging) settle(step, version)
                }
            } finally {
                offset = 0f
                entering = false
            }
        }
    }
}

@Composable
internal fun MiniPlayer(
    s: PlayerState,
    morph: Float,
    phase: () -> Float,
    fraction: () -> Float,
    modifier: Modifier,
    dockWidth: Dp,
    swipe: MiniSwipe,
    flight: TransportFlight?,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.weight(1f).clipToBounds(), contentAlignment = Alignment.CenterStart) {
            val hint by remember(swipe) { derivedStateOf { if (swipe.entering) 0 else -swipe.offset.sign.toInt() } }
            if (hint != 0) {
                Text(if (hint > 0) "下一首" else "上一首",
                    Modifier.align(if (hint > 0) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
                        .padding(horizontal = 6.dp).graphicsLayer {
                            translationX = hint * (size.width + 12.dp.toPx() - abs(swipe.offset)).coerceAtLeast(0f)
                            alpha = (abs(swipe.offset) / 54.dp.toPx()).coerceIn(0f, 1f)
                        }, style = MaterialTheme.typography.labelMedium, color = cs.primary, maxLines = 1)
            }
            Column(Modifier.fillMaxWidth().graphicsLayer {
                translationX = swipe.offset
                alpha = if (swipe.entering) (1f - abs(swipe.offset) / 64.dp.toPx()).coerceIn(0f, 1f) else 1f
            }) {
                MarqueeGroup {
                    MovingLabel(s.track?.name.orEmpty(), MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    MovingLabel(s.track?.artist.orEmpty(), MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                Wave(
                    fraction,
                    morph.coerceIn(0f, 1f),
                    phase,
                    Modifier.fillMaxWidth().padding(end = 6.dp),
                    accent = cs.primary,
                    remaining = cs.onSurfaceVariant.copy(alpha = .38f),
                    amplitudeDp = 1.5.dp,
                    strokeDp = 2.dp,
                )
            }
        }
        s.together.takeIf { it.room != null }?.let { session ->
            BadgedBox(badge = { if (session.unread > 0) Badge() }) {
                Action(Glyph.Together, "返回一起听", session::open, ActionTone.Primary, size = 48.dp)
            }
        }
        if (flight != null) Spacer(flight.dock)
        else Transport(
            s.transportPlaying,
            morph.coerceIn(0f, 1f),
            phase,
            48.dp,
        ) {
            s.togglePlayback()
        }
        val showNext = dockWidth >= 424.dp
        if (showNext) Action(Glyph.Next, "下一首", { s.skip(1) }, tone = ActionTone.Ghost, size = 48.dp)
        if (dockWidth >= 482.dp) VolumeControl(s, inDock = true)
        s.track?.let { DockSongMenu(s, it, if (showNext) SongMenuOrigin.NarrowDock else SongMenuOrigin.CompactDock) }
    }
}

@Composable
internal fun WidePlayerDock(s: PlayerState, morph: Float, phase: () -> Float, fraction: () -> Float, modifier: Modifier,
    flight: TransportFlight?) {
    val cs = MaterialTheme.colorScheme
    val song = s.track ?: return
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val preview = remember(song.id) { mutableStateOf<Float?>(null) }
        val roomy = maxWidth >= 760.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (roomy) 8.dp else 2.dp),
        ) {
            if (roomy) DockTitle(s) else {
                Column(Modifier.weight(1f).padding(end = 6.dp)) {
                    MarqueeGroup {
                        MovingLabel(song.name, MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val artistWidth = maxWidth * .42f
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.widthIn(max = artistWidth)) {
                                    PlayerArtistLink(s, song, MaterialTheme.typography.bodySmall, inDock = true)
                                }
                                Wave(fraction = fraction,
                                    morph = morph.coerceIn(0f, 1f), phase = phase, modifier = Modifier.weight(1f),
                                    remaining = cs.onSurfaceVariant.copy(alpha = .65f), amplitudeDp = 2.dp, strokeDp = 3.dp) {
                                    s.seekMs((it * song.durationMs).toLong())
                                }
                            }
                        }
                    }
                }
            }
            val liked = s.library.isLiked(song.id)
            if (roomy && !song.id.isDeviceSong) DockAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢这首歌", filled = liked, trackId = song.id) {
                scope.launch { s.library.favorite() }
            }
            if (roomy) ElapsedTime(s, preview, inDock = true)
            if (roomy) Wave(
                fraction,
                morph.coerceIn(0f, 1f),
                phase,
                Modifier.weight(1.15f),
                accent = cs.primary,
                remaining = cs.onSurfaceVariant.copy(alpha = .65f),
                amplitudeDp = 2.5.dp, preview = preview,
            ) {
                s.seekMs((it * song.durationMs).toLong())
            }
            if (roomy)
                Label(
                    timestamp(song.seconds),
                    MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurface,
                )
            Box {
                Row(horizontalArrangement = Arrangement.spacedBy(if (roomy) 8.dp else 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val neighbor = transportNeighbor(s)
                    if (roomy) DockAction(Glyph.Previous, "上一首", modifier = neighbor) { s.skip(-1) }
                    if (flight != null) Spacer(flight.dock)
                    else Transport(
                        s.transportPlaying,
                        morph.coerceIn(0f, 1f),
                        phase,
                        48.dp,
                        fill = cs.primary,
                        ink = cs.onPrimary,
                    ) {
                        s.togglePlayback()
                    }
                    DockAction(Glyph.Next, "下一首", modifier = neighbor) { s.skip(1) }
                    VolumeControl(s, inDock = true)
                    if (roomy) {
                        DockAction(Glyph.Queue, "待播队列") { s.nav.queue = true }
                    }
                    DockSongMenu(s, song, if (roomy) SongMenuOrigin.WideDock else SongMenuOrigin.NarrowDock)
                }
            }
        }
    }
}

@Composable
private fun DockSongMenu(s: PlayerState, song: TrackSummary, origin: SongMenuOrigin) {
    SongActions(s, song, origin = origin) { open ->
        DockAction(Glyph.More, "歌曲操作") { open() }
    }
}

@Composable
internal fun VolumeControl(s: PlayerState, inDock: Boolean) {
    var open by remember { mutableStateOf(false) }
    val icon = if (s.volume == 0f) Glyph.Muted else Glyph.Volume
    Box {
        if (inDock) DockAction(icon, "调节音量") { open = true }
        else Action(icon, "调节音量", { open = true }, tone = ActionTone.Ghost, size = 48.dp, iconSize = 24.dp)
        if (open) VolumePopup(s) { open = false }
    }
}

@Composable
internal fun VolumePopup(s: PlayerState, close: () -> Unit) {
    val slider = remember { FocusRequester() }
    val icon = if (s.volume == 0f) Glyph.Muted else Glyph.Volume
    val percent = "${(s.volume * 100).roundToInt()}%"
    DropdownMenu(
        expanded = true,
        onDismissRequest = close,
        modifier = Modifier.width(228.dp).onPreviewKeyEvent {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                close()
                true
            } else false
        },
        shape = RoundedCornerShape(20.dp),
    ) {
        LaunchedEffect(Unit) { slider.requestFocus() }
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label("音量", MaterialTheme.typography.titleSmall)
            Label(percent, MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), muted = true)
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Action(icon, if (s.volume == 0f) "取消静音" else "静音", s::toggleMute,
                tone = ActionTone.Ghost, size = 44.dp)
            IeySlider(
                value = s.volume,
                onValueChange = s::adjustVolume,
                onValueChangeFinished = s::saveVolume,
                modifier = Modifier.weight(1f).focusRequester(slider).semantics {
                    contentDescription = "播放音量"
                    stateDescription = percent
                },
            )
        }
    }
}

@Composable
private fun DockAction(icon: Glyph, label: String, filled: Boolean = true, modifier: Modifier = Modifier,
    trackId: ULong? = null, click: () -> Unit) {
    val reaction = trackId?.let { rememberReaction(it, filled, MaterialTheme.colorScheme.tertiary, click = click) }
    ControlHint(label) {
        QuietIconButton(onClick = reaction?.click ?: click,
            modifier = modifier.size(48.dp).then(reaction?.effect ?: Modifier).semantics { contentDescription = label }) {
            val colors = MaterialTheme.colorScheme
            Symbol(icon, Modifier.size(24.dp), if (icon == Glyph.Heart && filled) colors.tertiary else colors.onSurface, filled)
        }
    }
}

@Composable
private fun RowScope.DockTitle(s: PlayerState) {
    MarqueeGroup {
        Column(Modifier.weight(1f)) {
            MovingLabel(s.track?.name.orEmpty(),
                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
            PlayerArtistLink(s, s.track, MaterialTheme.typography.bodySmall, inDock = true)
        }
    }
}

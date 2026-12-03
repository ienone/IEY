@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*
import kotlin.time.TimeSource
import studio.iey.data.TrackSummary
import studio.iey.data.artist
import studio.iey.navigation.*
import studio.iey.theme.*

@Composable
internal fun FmHeading(modifier: Modifier = Modifier, compact: Boolean = false) {
    Box(modifier.heightIn(min = if (compact) 32.dp else 48.dp),
        contentAlignment = Alignment.CenterStart) {
        Label("私人 FM", if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            modifier = Modifier.testTag("fm-heading").semantics { heading() })
    }
}

@Composable
internal fun RadioTile(
    s: PlayerState,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val song = s.fmTrack
    val sleeve = song?.sleeve
    var sampled by remember(sleeve?.sampleKey) { mutableStateOf<AmbientPalette?>(null) }
    val source = sampled ?: s.appPalette.palette
    val colors = paletteScheme(source, s.dark)
    val playing = s.fmActive && s.playing
    val spec = if (s.reduced) snap<Color>() else MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val button by animateColorAsState(if (playing) colors.tertiary else colors.primary, spec)
    val buttonInk by animateColorAsState(if (playing) colors.onTertiary else colors.onPrimary, spec)
    val morph by animateFloatAsState(if (playing) 1f else 0f,
        if (s.reduced) snap() else MaterialTheme.motionScheme.fastSpatialSpec())
    val animateSpectrum = LocalVisualActivity.current && playing && !s.reduced && s.expansionTarget == 0f && s.stack.lastOrNull() == Tab.Home.name
    val surface = modifier.fillMaxWidth().testTag("fm-panel")
        .clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainer)
    val transport: @Composable (Dp) -> Unit = { size ->
        Transport(playing, morph, { 0f }, size, description = if (playing) "暂停私人 FM" else "播放私人 FM",
            radio = true, fill = button, ink = buttonInk) { scope.launch { s.toggleFm() } }
    }
    if (compact) {
        Row(surface.padding(start = 8.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            var showActions by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = song != null, role = Role.Button, onClickLabel = "曲目操作") { showActions = true }
                    .padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (sleeve != null) FmCover(sleeve, 24.dp) { sampled = it }
                    Column(Modifier.weight(1f)) {
                        Label(song?.name ?: if (s.fmLoading) "正在调频" else s.fmStatus,
                            MaterialTheme.typography.labelLarge, color = colors.onSurface)
                        if (song != null) {
                            Label(song.artist, MaterialTheme.typography.labelSmall, color = colors.onSurface)
                            FmSpectrum(s.audio, song.id, s.fmActive, animateSpectrum, colors.tertiary, true,
                                Modifier.fillMaxWidth().height(12.dp))
                        }
                    }
                }
                DropdownMenu(expanded = showActions && song != null, onDismissRequest = { showActions = false },
                    containerColor = colors.surfaceContainer) {
                    if (song != null) {
                        Column(Modifier.widthIn(max = 256.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Label(song.name, MaterialTheme.typography.titleSmall, color = colors.onSurface, maxLines = 3)
                            Label(song.artist, MaterialTheme.typography.bodySmall, color = colors.onSurface)
                        }
                        HorizontalDivider(color = colors.onSurface.copy(alpha = .16f))
                        FmTrackActions(s, song, scope, colors) { showActions = false }
                    }
                }
            }
            transport(48.dp)
        }
    } else {
        Box(surface.heightIn(min = 194.dp).padding(start = 18.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)) {
            val coverSize = (90.dp / androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)).coerceAtLeast(48.dp)
            Box(Modifier.align(Alignment.TopEnd)) { transport(72.dp) }
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth().padding(end = 62.dp).testTag("fm-identity"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (sleeve != null) FmCover(sleeve, coverSize) { sampled = it }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Label(song?.name ?: if (s.fmLoading) "正在调频" else s.fmStatus,
                            MaterialTheme.typography.titleLarge, color = colors.onSurface, maxLines = 2)
                        if (song != null) Label(song.artist, MaterialTheme.typography.bodyMedium, color = colors.onSurface, maxLines = 2)
                    }
                }
                if (song != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FmSpectrum(s.audio, song.id, s.fmActive, animateSpectrum, colors.tertiary, false,
                        Modifier.weight(1f).padding(end = 10.dp).height(40.dp))
                    Box {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            FmTrackActions(s, song, scope, colors)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FmTrackActions(
    s: PlayerState,
    song: TrackSummary,
    scope: CoroutineScope,
    colors: ColorScheme,
    dismissMenu: (() -> Unit)? = null,
) {
    val liked = s.isLiked(song.id)
    if (s.repository is studio.iey.data.MoreDiscovery && s.account != null) {
        var choosing by remember { mutableStateOf(false) }
        Box {
            if (dismissMenu != null) {
                DropdownMenuItem(text = { Label("调频 · ${s.radioMode.label}", color = colors.onSurface) },
                    onClick = { choosing = true })
            } else FmAction(Glyph.More, "调频", "调频 · ${s.radioMode.label}", colors, null, enabled = !s.fmLoading) {
                choosing = true
            }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                studio.iey.data.RadioMode.entries.forEach { mode ->
                    DropdownMenuItem(text = { Text(mode.label) },
                        trailingIcon = if (mode == s.radioMode) ({ SegmentedButtonDefaults.ActiveIcon() }) else null,
                        onClick = {
                            choosing = false
                            dismissMenu?.invoke()
                            scope.launch { s.chooseRadio(mode) }
                        })
                }
            }
        }
    }
    FmAction(Glyph.Heart, if (liked) "取消喜欢" else "喜欢", if (liked) "取消喜欢 FM 曲目" else "喜欢 FM 曲目", colors, dismissMenu, liked) {
        scope.launch { s.favorite(song) }
    }
    FmAction(Glyph.Discard, "丢弃这首歌", "丢弃 FM 曲目", colors, dismissMenu, enabled = !s.fmLoading) {
        scope.launch { s.advanceFm(true) }
    }
    FmAction(Glyph.Next, "下一首", "下一首 FM", colors, dismissMenu, enabled = !s.fmLoading) {
        scope.launch { s.advanceFm(false) }
    }
}

@Composable
private fun FmAction(
    icon: Glyph,
    title: String,
    label: String,
    colors: ColorScheme,
    dismissMenu: (() -> Unit)?,
    filled: Boolean = true,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    val ink = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f)
    if (dismissMenu != null) {
        DropdownMenuItem(
            text = { Label(title, color = ink) },
            leadingIcon = { Symbol(icon, Modifier.size(24.dp), ink, filled) },
            enabled = enabled, onClick = { dismissMenu(); click() },
        )
        return
    }
    val selected = icon == Glyph.Heart && filled
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .90f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())
    val corner by animateDpAsState(if (pressed || selected) 14.dp else 24.dp, MaterialTheme.motionScheme.fastSpatialSpec())
    ControlHint(title) {
        Box(
            Modifier.size(48.dp)
                .clickable(interactionSource = interactions, indication = null, enabled = enabled, role = Role.Button, onClick = click)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .clip(RoundedCornerShape(corner))
                .background(if (selected) colors.primary else colors.onSurface.copy(alpha = .10f))
                .indication(interactions, LocalIndication.current)
                .semantics { contentDescription = label },
            Alignment.Center,
        ) {
            Symbol(icon, Modifier.size(24.dp), if (selected) colors.onPrimary else ink, filled)
        }
    }
}

@Composable
private fun FmCover(sleeve: Sleeve, size: Dp, sampled: (AmbientPalette) -> Unit) {
    Artwork(sleeve, Modifier.size(size).testTag("fm-cover"), radius = size * .20f,
        decodePixels = if (size > 48.dp) 256 else 96, sampleFallback = false, onPalette = sampled)
}

@Composable
private fun FmSpectrum(
    audio: AudioController?,
    trackId: ULong?,
    fmActive: Boolean,
    animate: Boolean,
    ink: Color,
    compact: Boolean,
    modifier: Modifier,
) {
    val bandCount = if (compact) 8 else 16
    var visible by remember { mutableStateOf(false) }
    var bars by remember(audio, trackId, fmActive, bandCount) { mutableStateOf(SpectrumBars(bandCount)) }
    LaunchedEffect(audio, trackId, fmActive, bandCount, animate, visible) {
        if (audio == null || trackId == null || !fmActive || !animate || !visible) return@LaunchedEffect
        var spare = SpectrumBars(bandCount)
        var last = TimeSource.Monotonic.markNow()
        while (true) {
            val bands = audio.waveform(trackId)
            val seconds = (last.elapsedNow().inWholeMicroseconds / 1_000_000f).coerceIn(.005f, .12f)
            last = TimeSource.Monotonic.markNow()
            val previous = bars
            val next = previous.advance(bands, seconds, spare)
            if (next !== previous) {
                bars = next
                spare = previous
            }
            delay(32)
        }
    }
    Canvas(modifier.testTag("fm-waveform").onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }) {
        drawFmSpectrum(bars, ink, compact)
    }
}

internal fun DrawScope.drawFmSpectrum(frame: SpectrumBars, ink: Color, compact: Boolean) {
    val step = center.x / frame.heights.size
    val stroke = minOf(step * .70f, if (compact) 2.5.dp.toPx() else 5.dp.toPx(), size.height)
    val floor = size.height - stroke / 2
    val travel = size.height - stroke
    for (band in frame.heights.indices) {
        val offset = step * (band + .5f)
        val left = center.x - offset
        val right = center.x + offset
        val level = frame.heights[band]
        val top = floor - travel * level - .01f
        val color = ink.copy(alpha = .45f + .55f * level)
        drawLine(color, Offset(left, floor), Offset(left, top), stroke, StrokeCap.Round)
        drawLine(color, Offset(right, floor), Offset(right, top), stroke, StrokeCap.Round)
        if (!compact && (frame.peaks[band] - level) * travel > stroke) {
            val y = floor - travel * frame.peaks[band]
            val halfWidth = stroke * .27f
            val peak = ink.copy(alpha = .62f)
            drawLine(peak, Offset(left - halfWidth, y), Offset(left + halfWidth, y), stroke * .38f, StrokeCap.Round)
            drawLine(peak, Offset(right - halfWidth, y), Offset(right + halfWidth, y), stroke * .38f, StrokeCap.Round)
        }
    }
}

internal class SpectrumBars(val heights: FloatArray, val peaks: FloatArray) {
    constructor(count: Int) : this(FloatArray(count), FloatArray(count))

    fun advance(bands: ByteArray?, seconds: Float, next: SpectrumBars = SpectrumBars(heights.size)): SpectrumBars {
        val count = heights.size
        val size = bands?.size ?: 0
        val rise = 1f - exp(-seconds / .018f)
        val fall = 1f - exp(-seconds / .095f)
        var changed = false
        for (i in 0 until count) {
            var magnitude = 0
            if (bands != null) for (bin in i * size / count until (i + 1) * size / count) {
                magnitude = maxOf(magnitude, bands[bin].toInt() and 255)
            }
            val target = (magnitude / 255f).pow(1.4f)
            val level = heights[i] + (target - heights[i]) * if (target > heights[i]) rise else fall
            next.heights[i] = if (abs(level - target) < .002f) target else level
            next.peaks[i] = maxOf(next.heights[i], peaks[i] - seconds * 1.35f)
            changed = changed || next.heights[i] != heights[i] || next.peaks[i] != peaks[i]
        }
        return if (changed) next else this
    }
}

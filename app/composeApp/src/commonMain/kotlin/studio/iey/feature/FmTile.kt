@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*
import studio.iey.data.TrackSummary
import studio.iey.data.artist
import studio.iey.navigation.*
import studio.iey.theme.*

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
    val colors = remember(source, s.dark) { source.fmPalette(s.dark) }
    val playing = s.fmActive && s.playing
    val spec = if (s.reduced) snap<Color>() else MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val button by animateColorAsState(if (playing) colors.pause else colors.play, spec)
    val morph by animateFloatAsState(if (playing) 1f else 0f,
        if (s.reduced) snap() else MaterialTheme.motionScheme.fastSpatialSpec())
    val animateWave = LocalVisualActivity.current && playing && !s.reduced && s.expansionTarget == 0f && s.stack.lastOrNull() == Tab.Home.name
    val surface = modifier.fillMaxWidth().testTag("fm-panel")
        .clip(RoundedCornerShape(20.dp)).background(colors.paper)
    val transport: @Composable (Dp) -> Unit = { size ->
        Transport(playing, morph, { 0f }, size, description = if (playing) "暂停私人 FM" else "播放私人 FM",
            radio = true, fill = button, ink = colors.onButton) { scope.launch { s.toggleFm() } }
    }
    if (compact) {
        Column(surface, verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sleeve != null) FmCover(sleeve, 24.dp) { sampled = it }
                        Label("私人 FM", MaterialTheme.typography.titleMedium, color = colors.ink)
                    }
                    FmWaveform(s.audio, song?.id, s.fmActive, animateWave, colors.wave, true,
                        Modifier.fillMaxWidth().height(12.dp))
                }
                transport(48.dp)
            }
            var showActions by remember { mutableStateOf(false) }
            Box {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = song != null, role = Role.Button, onClickLabel = "曲目操作") { showActions = true }
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(song?.name ?: if (s.fmLoading) "正在调频" else s.fmStatus, MaterialTheme.typography.labelMedium, color = colors.ink)
                        if (song != null) Label(song.artist, MaterialTheme.typography.labelSmall, color = colors.ink.copy(alpha = .85f))
                    }
                    if (song != null) Symbol(Glyph.Down, Modifier.size(16.dp), colors.ink)
                }
                DropdownMenu(expanded = showActions && song != null, onDismissRequest = { showActions = false },
                    containerColor = colors.paper) {
                    if (song != null) {
                        Column(Modifier.widthIn(max = 256.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Label(song.name, MaterialTheme.typography.titleSmall, color = colors.ink, maxLines = 3)
                            Label(song.artist, MaterialTheme.typography.bodySmall, color = colors.ink)
                        }
                        HorizontalDivider(color = colors.ink.copy(alpha = .16f))
                        FmTrackActions(s, song, scope, colors) { showActions = false }
                    }
                }
            }
        }
    } else {
        Column(surface.heightIn(min = 224.dp).padding(start = 18.dp, end = 12.dp, top = 0.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Label("私人 FM", MaterialTheme.typography.titleLarge, color = colors.ink, modifier = Modifier.weight(1f).padding(top = 10.dp))
                Box(Modifier.padding(top = 8.dp)) { transport(72.dp) }
            }
            if (song != null) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (sleeve != null) FmCover(sleeve, 90.dp) { sampled = it }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Label(song.name, MaterialTheme.typography.titleLarge, color = colors.ink, maxLines = 2)
                        Label(song.artist, MaterialTheme.typography.bodyMedium, color = colors.ink, maxLines = 2)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FmWaveform(s.audio, song.id, s.fmActive, animateWave, colors.wave, false,
                        Modifier.weight(1f).padding(end = 10.dp).height(40.dp))
                    FmTrackActions(s, song, scope, colors)
                }
            } else Label(if (s.fmLoading) "正在调频" else s.fmStatus, MaterialTheme.typography.bodySmall, color = colors.ink)
        }
    }
}

@Composable
private fun FmTrackActions(
    s: PlayerState,
    song: TrackSummary,
    scope: CoroutineScope,
    colors: FmPalette,
    dismissMenu: (() -> Unit)? = null,
) {
    val liked = s.isLiked(song.id)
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
    colors: FmPalette,
    dismissMenu: (() -> Unit)?,
    filled: Boolean = true,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    val ink = if (enabled) colors.ink else colors.ink.copy(alpha = .38f)
    if (dismissMenu != null) {
        DropdownMenuItem(
            text = { Label(title, color = ink) },
            leadingIcon = { Symbol(icon, Modifier.size(24.dp), ink, filled) },
            enabled = enabled, onClick = { dismissMenu(); click() },
        )
        return
    }
    val selected = icon == Glyph.Heart && filled
    ControlHint(title) {
        Box(
            Modifier.size(48.dp)
                .clip(CircleShape)
                .background(if (selected) colors.play else colors.ink.copy(alpha = .10f))
                .clickable(enabled = enabled, role = Role.Button, onClick = click)
                .semantics { contentDescription = label },
            Alignment.Center,
        ) {
            Symbol(icon, Modifier.size(24.dp), if (selected) colors.onButton else ink, filled)
        }
    }
}

@Composable
private fun FmCover(sleeve: Sleeve, size: Dp, sampled: (AmbientPalette) -> Unit) {
    Artwork(sleeve, Modifier.size(size).testTag("fm-cover"), radius = size * .20f,
        decodePixels = if (size > 48.dp) 256 else 96, sampleFallback = false, onPalette = sampled)
}

@Composable
private fun FmWaveform(
    audio: AudioController?,
    trackId: ULong?,
    fmActive: Boolean,
    animate: Boolean,
    ink: Color,
    compact: Boolean,
    modifier: Modifier,
) {
    var visible by remember { mutableStateOf(false) }
    var levels by remember(audio, trackId, fmActive) { mutableStateOf(byteArrayOf()) }
    LaunchedEffect(audio, trackId, animate, visible) {
        if (audio == null || trackId == null || !animate || !visible) return@LaunchedEffect
        while (true) {
            val next = audio.waveform(trackId)
            if (next != null && !next.contentEquals(levels)) levels = next
            delay(40)
        }
    }
    Canvas(modifier.testTag("fm-waveform").onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }) {
        // Fixed columns react to fast and slow envelopes of the most recent PCM.
        val samples = levels
        fun energy(count: Int): Float {
            val n = minOf(count, samples.size)
            if (n == 0) return 0f
            var sum = 0f
            for (j in samples.size - n until samples.size) sum += (samples[j].toInt() and 255) / 255f
            return (sum / n).pow(.65f)
        }
        val attack = energy(2)
        val body = energy(6)
        val sustain = energy(13)
        val bins = if (compact) 15 else 31
        val gap = size.width / bins
        val stroke = minOf(gap * .62f, 4.dp.toPx())
        for (i in 0 until bins) {
            val distance = abs(2f * i / (bins - 1) - 1f)
            val level = when (i % 3) { 0 -> attack; 1 -> body; else -> sustain }
            val half = level * (1f - .7f * distance) * (size.height - stroke) * .5f
            val x = (i + .5f) * gap
            drawLine(ink.copy(alpha = if (half < .5f) .46f else 1f),
                Offset(x, center.y - half), Offset(x, center.y + half + .01f), stroke, StrokeCap.Round)
        }
    }
}

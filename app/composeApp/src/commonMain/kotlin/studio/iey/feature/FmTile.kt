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
    Box(
        modifier.fillMaxWidth()
            .then(if (compact) Modifier else Modifier.heightIn(min = 224.dp))
            .testTag("fm-panel")
            .clip(RoundedCornerShape(20.dp))
            .background(colors.paper)
    ) {
        Row(
            Modifier.align(Alignment.Center).fillMaxWidth()
                .padding(start = if (compact) 14.dp else 20.dp, end = if (compact) 48.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!compact && sleeve != null) FmCover(sleeve, 90.dp) { sampled = it }
            FmWaveform(
                s.audio, song?.id, s.fmActive,
                playing && !s.reduced && s.expansionTarget == 0f && s.stack.lastOrNull() == Tab.Home.name,
                colors.wave, compact,
                Modifier.weight(1f).height(if (compact) 22.dp else 80.dp),
            )
        }
        Row(
            Modifier.padding(start = if (compact) 14.dp else 20.dp, top = if (compact) 10.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (compact && sleeve != null) FmCover(sleeve, 24.dp) { sampled = it }
            Label("私人 FM", if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                color = colors.ink)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = 6.dp)) {
            Transport(
                playing,
                morph,
                0f,
                if (compact) 38.dp else 72.dp,
                description = if (playing) "暂停私人 FM" else "播放私人 FM",
                radio = true,
                fill = button,
                ink = colors.onButton,
            ) {
                scope.launch { s.toggleFm() }
            }
        }
        if (compact) {
            var showActions by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.BottomStart)) {
                Row(
                    Modifier.clickable(enabled = song != null, role = Role.Button) {
                            showActions = true
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(
                        song?.name ?: if (s.fmLoading) "正在调频" else s.fmStatus,
                        MaterialTheme.typography.labelMedium,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (song != null)
                        Symbol(Glyph.Down, Modifier.size(12.dp), colors.ink)
                }
                DropdownMenu(
                    expanded = showActions && song != null,
                    onDismissRequest = { showActions = false },
                    containerColor = colors.paper,
                ) {
                    if (song != null) {
                        Column(Modifier.widthIn(max = 256.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Label(song.name, MaterialTheme.typography.titleSmall, color = colors.ink, maxLines = 3)
                            Label(song.artist, MaterialTheme.typography.bodySmall, color = colors.ink)
                        }
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            FmTrackActions(s, song, scope, colors.ink) { showActions = false }
                        }
                    }
                }
            }
        } else
            Row(
                Modifier.align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 12.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (song != null) {
                    Column(Modifier.weight(1f).padding(start = 2.dp)) {
                        Label(
                            song.name,
                            MaterialTheme.typography.titleLarge,
                            color = colors.ink,
                        )
                        Label(
                            song.artist,
                            MaterialTheme.typography.bodySmall,
                            color = colors.ink,
                        )
                    }
                    FmTrackActions(s, song, scope, colors.ink)
                } else
                    Label(
                        if (s.fmLoading) "正在调频" else s.fmStatus,
                        MaterialTheme.typography.bodySmall,
                        color = colors.ink,
                    )
            }
    }
}

@Composable
private fun FmTrackActions(
    s: PlayerState,
    song: TrackSummary,
    scope: CoroutineScope,
    ink: Color,
    onAction: () -> Unit = {},
) {
    val liked = s.isLiked(song.id)
    FmAction(Glyph.Heart, if (liked) "取消喜欢 FM 曲目" else "喜欢 FM 曲目", ink, liked) {
        scope.launch { s.favorite(song) }
        onAction()
    }
    FmAction(Glyph.Discard, "丢弃 FM 曲目", ink) {
        scope.launch { s.advanceFm(true) }
        onAction()
    }
    FmAction(Glyph.Next, "下一首 FM", ink) {
        scope.launch { s.advanceFm(false) }
        onAction()
    }
}

@Composable
private fun FmAction(icon: Glyph, label: String, ink: Color, filled: Boolean = true, click: () -> Unit) {
    Box(
        Modifier.size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = click)
            .semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Symbol(icon, Modifier.size(18.dp), ink, filled)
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
        val bins = if (compact) 32 else 64
        val samples = levels
        val gap = size.width / bins
        val stroke = (gap * .56f).coerceAtMost(3.5.dp.toPx())
        // Limit gain on quiet introductions while keeping the dynamics within this window visible.
        val reference = max(48, samples.maxOfOrNull { it.toInt() and 255 } ?: 0)
        for (i in 0 until bins) {
            val first = i * samples.size / bins
            val end = (i + 1) * samples.size / bins
            var level = 0
            for (j in first until end) level = max(level, samples[j].toInt() and 255)
            val amplitude = sqrt(level.toFloat() / reference)
            val x = (i + .5f) * gap
            val half = amplitude * (size.height - stroke) * .5f
            if (level == 0) drawCircle(ink.copy(alpha = .46f), stroke / 2, Offset(x, center.y))
            else drawLine(ink, Offset(x, center.y - half), Offset(x, center.y + half), stroke, StrokeCap.Round)
        }
    }
}

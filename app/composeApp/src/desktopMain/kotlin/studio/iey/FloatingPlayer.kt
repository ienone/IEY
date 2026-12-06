package studio.iey

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import studio.iey.data.artist
import studio.iey.feature.*
import studio.iey.navigation.PlayerState
import studio.iey.theme.IeyTheme

@Composable
internal fun FloatingPlayerWindow(s: PlayerState) {
    var pinned by remember { mutableStateOf(true) }
    val window = rememberWindowState(width = 520.dp, height = 204.dp)
    Window(onCloseRequest = { s.floatingPlayer = false }, state = window, alwaysOnTop = pinned,
        title = "IEY　桌面歌词") {
        SideEffect { this.window.minimumSize = java.awt.Dimension(360, 160) }
        IeyTheme(s.playbackPalette, s.dark, s.reduced, s.paletteStyle, s.highContrastDark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                FloatingPlayerContent(s, pinned) { pinned = !pinned }
            }
        }
    }
}

@Composable
internal fun FloatingPlayerContent(s: PlayerState, pinned: Boolean, togglePin: () -> Unit) {
    val song = s.track
    val lines = rememberLyricCues(s, romanization = false).orEmpty()
    val line by remember(lines, s) { derivedStateOf {
        val time = s.positionMs - s.lyricOffset
        lines.getOrNull(lines.cueAt(time) { it.line.startMs })
    } }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
        val wide = maxWidth >= 440.dp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (song != null && wide) Artwork(song.sleeve, Modifier.size(46.dp), decodePixels = 128)
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    MarqueeGroup {
                        MovingLabel(song?.name ?: "等待播放", MaterialTheme.typography.titleMedium)
                        if (song != null) MovingLabel(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                    }
                }
                if (song != null) {
                    Action(Glyph.Previous, "上一首", { s.skip(-1) }, size = 40.dp)
                    val morph by animateFloatAsState(if (s.playing) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
                    Transport(s.playing, morph, { 0f }, 48.dp, toggle = s::togglePlayback)
                    Action(Glyph.Next, "下一首", { s.skip(1) }, size = 40.dp)
                }
                FilterChip(selected = pinned, onClick = togglePin, label = { Text("置顶") })
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val show: @Composable (LyricCue?) -> Unit = { cue ->
                    if (cue?.gap != null) {
                        val colors = MaterialTheme.colorScheme
                        MusicalPause(cue.gap, Modifier.fillMaxWidth(), TextAlign.Center, 1f,
                            colors.onSurface.copy(alpha = .38f), colors.primary) {
                            cue.pauseProgress(s.positionMs - s.lyricOffset)
                        }
                    } else SelectionContainer {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(cue?.line?.text ?: song?.name.orEmpty(), style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center, maxLines = 2)
                            if (s.lyricTranslations && !cue?.line?.translation.isNullOrBlank())
                                Label(cue.line.translation.orEmpty(), muted = true)
                        }
                    }
                }
                if (s.reduced) show(line) else AnimatedContent(line, label = "桌面歌词") { show(it) }
            }
            if (song != null && song.durationMs > 0)
                LinearProgressIndicator(progress = { (s.positionMs.toFloat() / song.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth())
        }
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.navigationevent.*
import androidx.navigationevent.compose.*
import studio.iey.data.*
import studio.iey.navigation.PlayerState

@Composable
internal fun BoxScope.AudioInfoOverlay(s: PlayerState, compact: Boolean) {
    val event = rememberNavigationEventState(NavigationEventInfo.None)
    val drag =
        (event.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent?.progress
    val motion = MaterialTheme.motionScheme
    val open by animateFloatAsState(if (s.audioInfo) 1f else 0f, motion.fastEffectsSpec())
    val rebound by animateFloatAsState(drag ?: 0f, motion.defaultSpatialSpec())
    val visibility = (open * (1f - .82f * (drag ?: rebound))).coerceIn(0f, 1f)
    NavigationBackHandler(
        event,
        isBackEnabled = s.audioInfo,
        onBackCompleted = { s.audioInfo = false },
    )
    if (visibility <= 0f) return
    val colors = MaterialTheme.colorScheme
    val close = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) { if (input.inputMode == InputMode.Keyboard) close.requestFocus() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .38f * visibility)).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClickLabel = "关闭音频信息",
        ) {
            s.audioInfo = false
        }
    )
    val shape = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(28.dp)
    val travel = if (s.reduced) 0f else 1f - visibility
    Surface(
        modifier = Modifier.align(if (compact) Alignment.BottomCenter else Alignment.Center)
            .padding(horizontal = if (compact) 0.dp else 16.dp, vertical = if (compact) 0.dp else 12.dp)
            .widthIn(max = if (compact) 600.dp else 450.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)).fillMaxWidth()
            .graphicsLayer {
                alpha = visibility
                if (compact) translationY = travel * size.height * .35f
                else { scaleX = 1f - travel * .045f; scaleY = scaleX }
            }.semantics { paneTitle = "音频信息" }.testTag("audio-info-panel"),
        color = colors.surfaceContainerHigh, contentColor = colors.onSurface,
        shape = shape, shadowElevation = 6.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, top = 6.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Label("音频信息", MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Action(if (compact) Glyph.Down else Glyph.Close, "关闭音频信息", { s.audioInfo = false },
                    tone = ActionTone.Ghost, size = 48.dp, modifier = Modifier.focusRequester(close))
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp)) {
                val stream = s.stream
                val song = s.track
                val availability = when (stream?.availability) {
                    Availability.Playable -> "完整曲目"
                    Availability.TrialOnly -> stream.trialRange?.let {
                        "试听 ${timestamp((it.startMs / 1000).toInt())}–${timestamp((it.endMs / 1000).toInt())}"
                    } ?: "仅限试听"
                    Availability.Expired -> "播放链接已过期"
                    Availability.Unavailable -> "暂不可播"
                    null -> null
                }
                Column(Modifier.fillMaxWidth().background(colors.secondaryContainer, RoundedCornerShape(18.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Label("音质", MaterialTheme.typography.labelLarge, color = colors.onSecondaryContainer)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        Label(stream?.actualQuality?.label ?: if (stream == null) "暂无音源信息" else "未知",
                            MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onSecondaryContainer, maxLines = 2)
                        if (availability != null) Label(availability, MaterialTheme.typography.labelMedium,
                            color = colors.onTertiaryContainer, modifier = Modifier.background(colors.tertiaryContainer,
                                RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
                val format = stream?.format
                val metrics = remember(format) { buildList {
                    format?.codec?.let { add("编码" to it) }
                    format?.sampleRateHz?.let { add("采样率" to kilohertz(it)) }
                    format?.bitrateBps?.let { add("码率" to ("${(it.toLong() + 500L) / 1000L} kbps")) }
                } }
                if (metrics.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                        if (maxWidth / metrics.size >= 88.dp * fontScale) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((key, value) in metrics) Column(Modifier.weight(1f)) {
                                    Label(key, MaterialTheme.typography.labelMedium, muted = true)
                                    Label(value, MaterialTheme.typography.titleMedium, maxLines = 2)
                                }
                            }
                        } else Column { metrics.forEach { (key, value) -> InfoLine(key, value) } }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
                song?.album?.takeIf { it.isNotBlank() }?.let { album ->
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label("专辑", MaterialTheme.typography.labelMedium, muted = true)
                        Text(album, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                format?.sizeBytes?.takeIf { it > 0 }?.let { bytes ->
                    val size = if (bytes >= 1_000_000) "${decimal(bytes, 1_000_000)} MB" else "${decimal(bytes, 1000)} kB"
                    InfoLine("文件大小", size)
                }
            }
        }
    }
}

internal fun kilohertz(hz: Int): String {
    val fraction = (hz % 1000).toString().padStart(3, '0').trimEnd('0')
    return if (fraction.isEmpty()) "${hz / 1000} kHz" else "${hz / 1000}.$fraction kHz"
}

private fun decimal(value: Long, divisor: Int): String {
    val tenths = (value + divisor / 20) / (divisor / 10)
    return if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
}

@Composable
private fun InfoLine(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(key, MaterialTheme.typography.bodyMedium, muted = true, maxLines = 2)
        Text(value, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End)
    }
}

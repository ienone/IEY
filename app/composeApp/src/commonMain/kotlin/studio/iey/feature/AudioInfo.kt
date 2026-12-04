@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import studio.iey.navigation.backEvent
import studio.iey.navigation.panelVisibility
import androidx.compose.foundation.*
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.navigationevent.*
import androidx.navigationevent.compose.*
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import kotlinx.coroutines.CancellationException

@Composable
internal fun BoxScope.AudioInfoOverlay(s: PlayerState, compact: Boolean) {
    val event = rememberNavigationEventState(NavigationEventInfo.None)
    val visibility = panelVisibility(s.audioInfo, event.transitionState.backEvent)
    NavigationBackHandler(
        event,
        isBackEnabled = s.audioInfo,
        onBackCompleted = { s.audioInfo = false },
    )
    if (!s.audioInfo && !visibility.visible) return
    val colors = MaterialTheme.colorScheme
    val close = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) { if (input.inputMode == InputMode.Keyboard) close.requestFocus() }
    visibility.Scrim("关闭音频信息", .38f) { s.audioInfo = false }
    val shape = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(28.dp)
    Surface(
        modifier = Modifier.align(if (compact) Alignment.BottomCenter else Alignment.Center)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
            .padding(horizontal = if (compact) 0.dp else 16.dp, vertical = if (compact) 0.dp else 12.dp)
            .widthIn(max = if (compact) 600.dp else 450.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)).fillMaxWidth()
            .graphicsLayer {
                alpha = visibility.fraction
                val travel = if (s.reduced) 0f else 1f - alpha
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
                    Label("当前音质", MaterialTheme.typography.labelLarge, color = colors.onSecondaryContainer)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        Label(stream?.actualQuality?.label ?: if (song?.id?.isDeviceSong == true) "本地文件" else if (stream == null) "暂无音源信息" else "未知",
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
                    format?.sizeBytes?.takeIf { it > 0 }?.let { bytes ->
                        add("文件大小" to if (bytes >= 1_000_000) "${decimal(bytes, 1_000_000)} MB" else "${decimal(bytes, 1000)} kB")
                    }
                } }
                if (metrics.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                        val width = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
                        val columns = when {
                            width >= 90.dp * metrics.size -> metrics.size
                            width >= 180.dp -> 2
                            else -> 1
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            metrics.chunked(columns).forEach { line ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for ((label, value) in line) Column(Modifier.weight(1f)) {
                                        Label(label, MaterialTheme.typography.labelMedium, muted = true)
                                        Label(value, MaterialTheme.typography.titleMedium, maxLines = 2)
                                    }
                                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
                if (song != null && !song.id.isDeviceSong) key(song.id, s.accountGeneration) {
                    PlaybackQualities(s, song.id)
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

// Typical membership tiers are hints. Track licensing and temporary benefits vary.
internal val Quality.membership: String? get() = when (this) {
    Quality.Standard, Quality.Higher, Quality.Exhigh -> null
    Quality.Lossless, Quality.Hires, Quality.Jyeffect -> "黑胶 VIP"
    Quality.Sky, Quality.Vivid, Quality.Jymaster -> "黑胶 SVIP"
}

@Composable
internal fun QualityLabel(quality: Quality) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(quality.label, maxLines = 1)
        quality.membership?.let {
            val colors = MaterialTheme.colorScheme
            Label(it, MaterialTheme.typography.labelSmall, color = colors.onTertiaryContainer,
                modifier = Modifier.background(colors.tertiaryContainer, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
internal fun QualityBadge(s: PlayerState, compact: Boolean = false) {
    val local = s.track?.id?.isDeviceSong == true
    val quality = s.stream?.actualQuality
    val label = when {
        local -> "本地"
        s.qualityChange != null -> "切换中"
        else -> when (quality) {
            Quality.Standard -> "标准"
            Quality.Higher -> "较高"
            Quality.Exhigh -> "极高"
            Quality.Lossless -> "SQ"
            Quality.Hires -> "Hi-Res"
            Quality.Jyeffect -> "高清环绕"
            Quality.Sky -> "沉浸环绕"
            Quality.Vivid -> "臻音"
            Quality.Jymaster -> "母带"
            null -> "音质"
        }
    }
    val hint = if (local) "本地音频信息" else "切换音质"
    val colors = MaterialTheme.colorScheme
    ControlHint(hint) {
        Box(Modifier.sizeIn(minWidth = 44.dp, minHeight = if (compact) 24.dp else 32.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { s.audioInfo = true }
            .semantics { contentDescription = hint; stateDescription = quality?.label ?: label },
            contentAlignment = Alignment.Center) {
            Label(label, MaterialTheme.typography.labelSmall, color = colors.primary,
                modifier = Modifier.border(1.dp, colors.primary.copy(alpha = .52f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp))
        }
    }
}

@Composable
private fun PlaybackQualities(s: PlayerState, id: ULong) {
    val levels by produceState<Set<Quality>?>(null, id, s.accountGeneration) {
        value = try { s.repository.songQualities(id) ?: Quality.entries.toSet() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { Quality.entries.toSet() }
    }
    val colors = MaterialTheme.colorScheme
    val active = s.stream?.actualQuality
    HorizontalDivider(color = colors.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("切换并设为首选", MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (active != s.preferredQuality && levels?.contains(s.preferredQuality) == true) {
            Label("首选 · ${s.preferredQuality.label}", MaterialTheme.typography.labelMedium, muted = true)
        }
    }
    val message = s.qualityChange?.let { "正在切换到${it.quality.label}…" } ?: s.qualityMessage
    if (message != null) Text(message, color = colors.primary, style = MaterialTheme.typography.bodySmall)
    val available = levels
    if (available == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 16.dp))
        return
    }
    Quality.entries.forEach { quality ->
        val selected = active == quality
        if (!selected && quality !in available) return@forEach
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .clickable(role = Role.Button) { s.switchQuality(quality) }
            .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { QualityLabel(quality) }
            if (selected) Label("当前", MaterialTheme.typography.labelMedium, color = colors.onSecondaryContainer)
        }
    }
}

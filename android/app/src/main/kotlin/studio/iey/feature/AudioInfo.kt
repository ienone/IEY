@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import kotlinx.coroutines.CancellationException

internal val SongMenuWidth = 248.dp

// Begin the single rendition lookup in the parent menu. Keep that menu mounted
// until we know the row count so a bottom-anchored popup moves only once.
@Composable
internal fun rememberQualities(s: PlayerState, id: ULong): Set<Quality>? {
    if (id.isDeviceSong) return emptySet()
    var levels by remember(s, id, s.accountGeneration) { mutableStateOf(s.cachedQualities(id)) }
    LaunchedEffect(s, id, s.accountGeneration) {
        if (levels == null) levels = try { s.loadQualities(id) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { emptySet() }
    }
    return levels
}

@Composable
internal fun AudioMenu(s: PlayerState, song: TrackSummary, levels: Set<Quality>, back: () -> Unit) {
    val current = s.track?.id == song.id
    Column(Modifier.fillMaxWidth().testTag("audio-info-panel")) {
        val stream = s.stream?.takeIf { current && it.songId == song.id }
        AudioHeader(if (current) "音质" else "首选音质", stream?.format, back)
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            if (current) {
                val status = when (stream?.availability) {
                    Availability.Expired -> "播放链接已过期"
                    Availability.Unavailable -> "暂不可播"
                    null -> "暂无音源信息"
                    else -> when {
                        song.id.isDeviceSong -> stream.actualQuality?.label ?: "本地文件"
                        stream.actualQuality == null -> "未知音质"
                        else -> null
                    }
                }
                status?.let { Label(it, MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
            }
            if (!song.id.isDeviceSong) key(song.id, s.accountGeneration) {
                PlaybackQualities(s, levels, current, stream?.actualQuality)
            }
        }
    }
}

@Composable
private fun AudioHeader(title: String, format: StreamFormat?, back: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val size = formatSize(format)
    val details = remember(format) { audioDetails(format) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        InlineAction(back, Modifier.weight(1f).semantics { contentDescription = "返回歌曲操作" }, inset = 12.dp) {
            Symbol(Glyph.Back)
            Spacer(Modifier.width(8.dp))
            Label(title, MaterialTheme.typography.titleSmall)
        }
        if (details.isNotEmpty() || size != null) {
            InlineAction(
                if (details.isEmpty()) null else ({ expanded = !expanded }),
                Modifier.semantics {
                    if (details.isNotEmpty()) contentDescription = if (expanded) "收起音频参数" else "展开音频参数"
                },
                inset = 12.dp,
            ) {
                if (size != null) Label(size, MaterialTheme.typography.bodySmall, muted = true,
                    modifier = Modifier.semantics { contentDescription = "文件大小 $size" })
                if (details.isNotEmpty()) {
                    if (size != null) Spacer(Modifier.width(4.dp))
                    Symbol(Glyph.Down, Modifier.size(20.dp).rotate(if (expanded) 180f else 0f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (expanded && details.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, value) in details) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(name, MaterialTheme.typography.bodySmall, muted = true, modifier = Modifier.weight(1f))
                    Label(value, MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

internal fun formatSize(format: StreamFormat?) = format?.sizeBytes?.takeIf { it > 0 }?.let {
    if (it >= 1_000_000) "${decimal(it, 1_000_000)} MB" else "${decimal(it, 1000)} kB"
}

internal fun audioDetails(format: StreamFormat?): List<Pair<String, String>> {
    return buildList {
        format?.codec?.takeIf { it.isNotBlank() }?.let { add("编码" to it) }
        format?.sampleRateHz?.takeIf { it > 0 }?.let { add("采样率" to kilohertz(it)) }
        format?.bitrateBps?.takeIf { it > 0 }?.let { add("码率" to "${(it.toLong() + 500L) / 1000L} kbps") }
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
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(quality.label)
        quality.membership?.let {
            val colors = MaterialTheme.colorScheme
            Label(it, MaterialTheme.typography.labelSmall, color = colors.onTertiaryContainer,
                modifier = Modifier.background(colors.tertiaryContainer, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
private fun PlaybackQualities(s: PlayerState, available: Set<Quality>, current: Boolean, actual: Quality?) {
    val colors = MaterialTheme.colorScheme
    val active = if (current) actual else s.preferredQuality
    val pending = if (current) s.qualityChange?.quality else null
    Spacer(Modifier.height(if (current) 8.dp else 4.dp))
    val message = if (current && s.qualityChange == null) s.qualityMessage else null
    if (message != null) Text(message, color = colors.primary, style = MaterialTheme.typography.bodySmall)
    if (available.isEmpty()) {
        Label("暂未获取到可用音质", MaterialTheme.typography.bodySmall, muted = true,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
    }
    Column(Modifier.selectableGroup()) {
        Quality.entries.forEach { quality ->
            val selected = active == quality
            val busy = pending == quality
            if (!selected && !busy && quality !in available) return@forEach
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(if (selected) colors.secondaryContainer else Color.Transparent)
                .selectable(selected, role = Role.RadioButton) {
                    if (current) s.switchQuality(quality) else s.preferQuality(quality)
                }
                .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { QualityLabel(quality) }
                if (busy) BusyIndicator(Modifier.size(18.dp).clearAndSetSemantics { contentDescription = "正在切换音质" }, strokeWidth = 2.dp)
                else if (current && !selected && quality == s.preferredQuality) Label("首选", MaterialTheme.typography.labelSmall, muted = true)
                else RadioButton(selected = selected, onClick = null)
            }
        }
    }
}

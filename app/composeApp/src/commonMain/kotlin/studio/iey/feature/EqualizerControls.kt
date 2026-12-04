package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import studio.iey.navigation.EqualizerSettings
import studio.iey.navigation.PlayerState

@Composable
internal fun EqualizerControls(s: PlayerState) {
    val settings = s.equalizer
    val presets = listOf("原声" to List(5) { 0 }, "低音" to listOf(5, 2, 0, 0, 0),
        "人声" to listOf(-2, 0, 3, 2, 0), "明亮" to listOf(0, 0, 1, 3, 4))
    SettingsGroup("均衡器") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { (label, bands) ->
                FilterChip(settings.bands == bands, { s.equalize(settings.copy(bands = bands)) }, { Text(label) })
            }
        }
        listOf("60 Hz", "250 Hz", "1 kHz", "4 kHz", "12 kHz", "平衡").forEachIndexed { i, label ->
            val balance = i == 5
            val value = if (balance) settings.balance else settings.bands[i]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(label, modifier = Modifier.width(64.dp))
                Slider(value.toFloat(), { raw ->
                    val next = raw.roundToInt()
                    s.equalize(if (balance) settings.copy(balance = next) else
                        settings.copy(bands = settings.bands.toMutableList().apply { this[i] = next }), save = false)
                }, Modifier.weight(1f).semantics { contentDescription = label },
                    valueRange = if (balance) -100f..100f else -12f..12f,
                    onValueChangeFinished = { s.equalize(s.equalizer) })
                Label(if (!balance) "$value dB" else when {
                    value < 0 -> "左 ${-value}"
                    value > 0 -> "右 $value"
                    else -> "居中"
                }, modifier = Modifier.width(62.dp).padding(start = 8.dp))
            }
        }
        TextButton(onClick = { s.equalize(EqualizerSettings()) }) { Text("恢复默认") }
        }
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import studio.iey.navigation.PlayerState
import studio.iey.navigation.SleepTimer

@Composable
internal fun SleepTimerControl(s: PlayerState, compact: Boolean) {
    var show by remember { mutableStateOf(false) }
    val timer = s.sleepTimer
    val remaining = when (timer) {
        null -> null
        is SleepTimer.AfterSong -> "曲终"
        is SleepTimer.Deadline -> {
            val minutes by produceState(remainingMinutes(timer), timer) {
                while (true) {
                    val left = timer.remaining()
                    value = remainingMinutes(timer)
                    if (left.inWholeMilliseconds <= 0) break
                    delay((left - (value - 1).minutes).inWholeMilliseconds.coerceAtLeast(1))
                }
            }
            "$minutes 分钟"
        }
    }
    val colors = MaterialTheme.colorScheme
    Box {
        if (remaining == null) ControlHint("定时停止播放") {
            Action(Glyph.Timer, "定时停止播放", { show = true }, if (show) ActionTone.Tonal else ActionTone.Ghost,
                size = 48.dp, iconSize = 24.dp)
        } else FilledTonalButton(onClick = { show = true },
            modifier = Modifier.heightIn(min = 48.dp).testTag("active-sleep-timer")
                .semantics { contentDescription = "定时停止播放，$remaining" },
            contentPadding = PaddingValues(horizontal = 12.dp)) {
            Symbol(Glyph.Timer, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(remaining)
        }
        if (show) {
            val choose: (SleepTimer?) -> Unit = { s.changeSleepTimer(it); show = false }
            val options: @Composable () -> Unit = {
                val rowPadding = PaddingValues(horizontal = 16.dp)
                Label("定时停止播放", if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp))
                for (minutes in listOf(15, 30, 45, 60)) {
                    DropdownMenuItem(text = { Text("$minutes 分钟后") }, contentPadding = rowPadding,
                        onClick = { choose(SleepTimer.Deadline(minutes.minutes)) })
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                s.track?.let { song ->
                    DropdownMenuItem(text = { Text("播完这首歌") }, contentPadding = rowPadding,
                        onClick = { choose(SleepTimer.AfterSong(song.id)) })
                }
                if (timer != null) DropdownMenuItem(text = { Text("取消定时", color = colors.error) }, contentPadding = rowPadding,
                    onClick = { choose(null) })
            }
            if (compact) ModalBottomSheet(onDismissRequest = { show = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 16.dp).testTag("sleep-timer-options")) { options() }
            } else DropdownMenu(expanded = true, onDismissRequest = { show = false }, shape = RoundedCornerShape(18.dp),
                modifier = Modifier.width(224.dp).testTag("sleep-timer-options"), containerColor = colors.surfaceContainerHighest,
                border = BorderStroke(1.dp, colors.outlineVariant)) {
                options()
            }
        }
    }
}

private fun remainingMinutes(timer: SleepTimer.Deadline): Int =
    ((timer.remaining().inWholeMilliseconds.coerceAtLeast(1L) - 1L) / 60_000L + 1L).toInt()

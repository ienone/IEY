@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import studio.iey.navigation.PlayerState
import studio.iey.navigation.SleepTimer

@Composable
internal fun sleepTimerRemaining(timer: SleepTimer?): String? {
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
    return remaining
}

@Composable
internal fun SleepTimerOptions(s: PlayerState, compact: Boolean, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val timer = s.sleepTimer
    val choose: (SleepTimer?) -> Unit = { s.changeSleepTimer(it); close() }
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
    if (compact) ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, bottom = 16.dp).testTag("sleep-timer-options")) { options() }
    } else IeyMenu(expanded = true, onDismissRequest = close, shape = RoundedCornerShape(18.dp),
        modifier = Modifier.width(224.dp).testTag("sleep-timer-options")) {
        options()
    }
}

private fun remainingMinutes(timer: SleepTimer.Deadline): Int =
    ((timer.remaining().inWholeMilliseconds.coerceAtLeast(1L) - 1L) / 60_000L + 1L).toInt()

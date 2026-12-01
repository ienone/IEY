package studio.iey.feature

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import studio.iey.data.PlayStats

internal fun listeningDuration(seconds: Long): String {
    if (seconds == 0L) return "0 分钟"
    if (seconds < 60L) return "${seconds} 秒"
    val minutes = seconds / 60
    if (minutes < 60) return "${minutes} 分钟"
    val hours = minutes / 60
    return if (minutes % 60 == 0L) "${hours} 小时" else "${hours} 小时 ${minutes % 60} 分钟"
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ListeningWeek(stats: PlayStats, today: Int, reduced: Boolean) {
    val cs = MaterialTheme.colorScheme
    var selected by rememberSaveable(today) { mutableStateOf<Int?>(null) }
    val day = selected
    val days = "一二三四五六日"
    Surface(shape = RoundedCornerShape(28.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label((if (day == null) "本周" else "星期${days[day]}") + " · 本机播放时长",
                        MaterialTheme.typography.labelLarge)
                    Label(listeningDuration(if (day == null) stats.totalSeconds else stats.secondsByDay[day]),
                        MaterialTheme.typography.headlineLarge, maxLines = 2)
                }
                if (day != null) TextButton(onClick = { selected = null }) { Text("本周合计") }
            }
            val peak = stats.secondsByDay.max().coerceAtLeast(1)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val chartWidth = maxOf(maxWidth, 44.dp * 7)
                Row(Modifier.horizontalScroll(rememberScrollState()).width(chartWidth).selectableGroup()) {
                    stats.secondsByDay.forEachIndexed { index, seconds ->
                        val chosen = index == selected
                        val height by animateDpAsState(
                            72.dp * (seconds.toFloat() / peak), if (reduced) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(),
                        )
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (chosen) cs.surfaceContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .selectable(chosen, enabled = index <= today, role = Role.RadioButton) { selected = index }
                            .semantics { contentDescription = "星期${days[index]}，${listeningDuration(seconds)}" }
                            .testTag("stats-day-$index").padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Column(Modifier.height(96.dp), verticalArrangement = Arrangement.Bottom,
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                if (day == null && seconds > 0L && seconds == peak) {
                                    val amount = when {
                                        seconds >= 3600 -> "${seconds / 3600}时"
                                        seconds >= 60 -> "${seconds / 60}分"
                                        else -> "${seconds}秒"
                                    }
                                    Label(amount, MaterialTheme.typography.labelSmall)
                                }
                                val bar = when {
                                    seconds == 0L -> cs.onSecondaryContainer.copy(alpha = .32f)
                                    else -> cs.secondary
                                }
                                if (index <= today) Spacer(Modifier.width(if (seconds == 0L) 5.dp else 22.dp)
                                    .height(if (seconds == 0L) 4.dp else height.coerceIn(8.dp, 72.dp))
                                    .background(bar, CircleShape))
                            }
                            Label(if (index == today) "今天" else days[index].toString(), MaterialTheme.typography.labelMedium,
                                color = if (chosen) cs.onSurface else cs.onSecondaryContainer)
                        }
                    }
                }
            }
        }
    }
}

package studio.iey.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import studio.iey.data.*

@Composable
internal fun WeekBars(stats: PlayStats, today: Int) {
    val cs = MaterialTheme.colorScheme
    val peak = stats.secondsByDay.max().coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        stats.secondsByDay.forEachIndexed { index, seconds ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier =
                    Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "星期${"一二三四五六日"[index]} ${seconds / 60} 分钟"
                    },
            ) {
                Box(
                    Modifier.width(8.dp)
                        .height(4.dp + 17.dp * (seconds.toFloat() / peak))
                        .background(if (seconds > 0) cs.primary else cs.outlineVariant, CircleShape)
                )
                Text(
                    "一二三四五六日"[index].toString(),
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            lineHeight = 12.sp,
                        ),
                    color = if (today == index) cs.primary else cs.onSurfaceVariant,
                )
            }
        }
    }
}

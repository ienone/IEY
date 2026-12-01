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
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .24f * visibility)).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClickLabel = "关闭音频信息",
        ) {
            s.audioInfo = false
        }
    )
    Surface(
        modifier =
            Modifier.align(if (compact) Alignment.BottomCenter else Alignment.Center)
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 352.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = visibility
                    translationY = (1f - visibility) * size.height * .36f
                }
                .semantics { paneTitle = "音频信息" },
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(start = 22.dp, top = 10.dp, end = 14.dp, bottom = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("音频信息", MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Action(
                    Glyph.Down,
                    "关闭音频信息",
                    { s.audioInfo = false },
                    tone = ActionTone.Ghost,
                    size = 48.dp,
                )
            }
            HorizontalDivider(color = colors.outlineVariant)
            val stream = s.stream
            InfoLine(
                "音质",
                when (stream?.actualQuality) {
                    Quality.Standard -> "标准"
                    Quality.Higher -> "较高"
                    Quality.Exhigh -> "极高"
                    Quality.Lossless -> "SQ 无损"
                    Quality.Hires -> "Hi-Res"
                    Quality.Jyeffect -> "高清环绕声"
                    Quality.Sky -> "沉浸环绕声"
                    Quality.Vivid -> "臻音"
                    Quality.Jymaster -> "超清母带"
                    null -> "未知"
                },
            )
            InfoLine(
                "播放范围",
                when (stream?.availability) {
                    Availability.Playable -> "完整曲目"
                    Availability.TrialOnly ->
                        stream.trialRange?.let {
                            "试听 ${timestamp((it.startMs / 1000).toInt())}–${timestamp((it.endMs / 1000).toInt())}"
                        } ?: "仅限试听"
                    Availability.Expired -> "播放链接已过期"
                    Availability.Unavailable -> "暂不可播"
                    null -> "暂无播放信息"
                },
            )
            InfoLine("专辑", s.track?.album.orEmpty())
        }
    }
}

@Composable
private fun InfoLine(key: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Label(key, MaterialTheme.typography.bodySmall, muted = true)
        Label(value, MaterialTheme.typography.titleMedium)
    }
}

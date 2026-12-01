package studio.iey.feature

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import studio.iey.data.LyricLine
import studio.iey.navigation.PlayerState

@Composable
internal fun Lyrics(s: PlayerState, compact: Boolean) {
    val lines = s.verses?.lines
    if (lines.isNullOrEmpty()) {
        Label(
            when {
                lines != null -> "暂无歌词"
                s.lyricsFailed -> "歌词加载失败"
                else -> "正在加载歌词"
            },
            muted = true,
        )
        return
    }
    key(s.track?.id) { SyncedLyrics(s, lines, compact) }
}

@Composable
private fun SyncedLyrics(s: PlayerState, lines: List<LyricLine>, compact: Boolean) {
    val current by remember(s, lines) { derivedStateOf { lines.indexOfLast { it.startMs <= s.positionMs } } }
    val target = current.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = target)
    var following by remember { mutableStateOf(true) }
    val browse = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) following = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(target, following, s.reduced) {
        if (following) {
            if (s.reduced || abs(list.firstVisibleItemIndex - target) > 3) list.scrollToItem(target)
            else list.animateScrollToItem(target)
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(max = 540.dp).fillMaxHeight().clipToBounds().testTag("lyric-stack")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(browse),
            state = list,
            contentPadding = PaddingValues(top = maxHeight * .34f, bottom = maxHeight * .66f),
        ) {
            itemsIndexed(lines) { index, line ->
                val active = index == current
                val range = s.stream?.trialRange
                val playable = range == null || line.startMs in range.startMs..range.endMs
                Column(
                    Modifier.fillMaxWidth().testTag("lyric-line-$index")
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = playable, role = Role.Button, onClickLabel = "定位到这句") {
                            s.seekMs(line.startMs)
                            following = true
                        }
                        .semantics { selected = active }
                        .padding(horizontal = 8.dp, vertical = if (compact) 6.dp else 10.dp)
                ) {
                    val ink = MaterialTheme.colorScheme.onSurface
                    val accent = MaterialTheme.colorScheme.primary
                    val size = s.lyricSize.scale * if (active) (if (compact) 26 else 36) else (if (compact) 18 else 24)
                    val text =
                        if (active && s.lyricWordTiming && line.words.isNotEmpty()) {
                            val position = s.positionMs
                            buildAnnotatedString {
                                for (word in line.words) {
                                    withStyle(SpanStyle(color = if (word.startMs <= position) accent else ink)) {
                                        append(word.text)
                                    }
                                }
                            }
                        } else AnnotatedString(line.text)
                    Text(
                        text,
                        Modifier.testTag("lyric-text-$index"),
                        color = if (active) accent else ink.copy(alpha = if (abs(index - current) <= 1) .8f else OuterLyricAlpha),
                        fontSize = size.sp,
                        lineHeight = (size * 1.28f).sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                    val translation = line.translation
                    if (s.lyricTranslations && !translation.isNullOrBlank() && translation.trim() != line.text.trim()) {
                        Text(
                            translation,
                            Modifier.padding(top = 3.dp),
                            fontSize = (s.lyricSize.scale * if (compact) 14 else 16).sp,
                            lineHeight = (s.lyricSize.scale * if (compact) 19 else 23).sp,
                            color = if (active) ink else ink.copy(alpha = .68f),
                        )
                    }
                }
            }
        }
        if (!following) {
            FilledTonalButton(
                onClick = { following = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 4.dp),
            ) { Text("回到当前歌词") }
        }
    }
}

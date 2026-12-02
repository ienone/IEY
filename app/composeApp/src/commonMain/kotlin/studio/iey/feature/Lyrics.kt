package studio.iey.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.launch
import studio.iey.data.LyricLine
import studio.iey.navigation.PlayerState

@Composable
internal fun Lyrics(s: PlayerState, compact: Boolean) {
    val lines = s.verses?.lines
    if (lines.isNullOrEmpty()) {
        val scope = rememberCoroutineScope()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label(when {
                lines != null -> "暂无歌词"
                s.lyricsFailed -> "歌词加载失败"
                else -> "正在加载歌词"
            }, muted = true)
            if (s.lyricsFailed && lines == null) {
                TextButton(onClick = { s.track?.id?.let { scope.launch { s.loadLyrics(it) } } }) {
                    Text("重新加载歌词")
                }
            }
        }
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
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(max = 540.dp).fillMaxHeight().clipToBounds().testTag("lyric-stack")
    ) {
        val anchor = with(LocalDensity.current) { -(maxHeight * .24f).roundToPx() }
        LaunchedEffect(target, following, s.reduced, anchor) {
            if (following) {
                if (s.reduced || abs(list.firstVisibleItemIndex - target) > 3) list.scrollToItem(target, anchor)
                else list.animateScrollToItem(target, anchor)
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(browse)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edge = (22.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(.14f)
                    val mask = Brush.verticalGradient(0f to Color.Transparent, edge to Color.Black,
                        (1f - edge) to Color.Black, 1f to Color.Transparent)
                    onDrawWithContent {
                        drawContent()
                        drawRect(mask, blendMode = BlendMode.DstIn)
                    }
                },
            state = list,
            contentPadding = PaddingValues(top = maxHeight * .10f, bottom = maxHeight * .66f),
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
                    // Measure the words at their reading size so inactive lines use the full column.
                    val readingScale = s.lyricSize.scale * if (active) 1f else .84f
                    val size = readingScale * if (compact) 26 else 34
                    val emphasis = animateFloatAsState(if (active) 1f else .985f, MaterialTheme.motionScheme.fastSpatialSpec())
                    val style = MaterialTheme.typography.headlineMedium.copy(fontSize = size.sp,
                        lineHeight = (size * 1.25f).sp, fontWeight = FontWeight.SemiBold, lineBreak = LineBreak.Heading)
                    Column(Modifier.graphicsLayer {
                        scaleX = emphasis.value
                        scaleY = emphasis.value
                        transformOrigin = TransformOrigin(0f, .5f)
                    }) {
                        val paragraph = Modifier.testTag("lyric-text-$index")
                        val timed = remember(line) { line.words.isNotEmpty() && line.words.joinToString("") { it.text } == line.text }
                        if (active && s.lyricWordTiming && timed) {
                            TimedLyricText(s, line, style, ink, accent, paragraph)
                        } else Text(line.text, paragraph, style = style,
                            color = if (active) accent else ink.copy(alpha = if (abs(index - current) <= 1) .8f else OuterLyricAlpha))
                        if (s.lyricRomanization && !line.romanization.isNullOrBlank()) {
                            Text(line.romanization, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyMedium,
                                fontSize = (readingScale * if (compact) 14 else 16).sp, color = ink.copy(alpha = .76f))
                        }
                        val translation = line.translation
                        if (s.lyricTranslations && !translation.isNullOrBlank() && translation.trim() != line.text.trim()) {
                            Text(translation, Modifier.padding(top = 3.dp), fontSize = (readingScale * if (compact) 15 else 18).sp,
                                lineHeight = (readingScale * if (compact) 20 else 24).sp,
                                color = if (active) ink else ink.copy(alpha = .72f))
                        }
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

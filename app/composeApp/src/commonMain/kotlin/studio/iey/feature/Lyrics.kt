package studio.iey.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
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

internal data class LyricCue(val sourceIndex: Int, val line: LyricLine, val gap: String? = null)

private fun String?.hasLyricText() = this?.any {
    !it.isWhitespace() && it.category != CharCategory.FORMAT && it != '\u2800' && it != '\u3164'
} == true

internal fun lyricCues(lines: List<LyricLine>, durationMs: Long, translations: Boolean, romanization: Boolean): List<LyricCue> {
    val cues = mutableListOf<LyricCue>()
    var blank: LyricCue? = null
    fun finishGap(end: Long, label: String) {
        val start = blank ?: return
        blank = null
        if (end - start.line.startMs >= 4_000 && (cues.lastOrNull()?.line?.startMs ?: -1L) < start.line.startMs)
            cues += start.copy(gap = label)
    }
    lines.forEachIndexed { index, line ->
        val original = line.text.hasLyricText()
        val translated = line.translation.hasLyricText()
        val romanized = line.romanization.hasLyricText()
        if (original || translated || romanized) {
            finishGap(line.startMs, if (cues.isEmpty()) "前奏" else "间奏")
            if (original || translations && translated || romanization && romanized) cues += LyricCue(index, line)
        } else if (blank == null && cues.lastOrNull()?.line?.startMs != line.startMs) blank = LyricCue(index, line)
    }
    if (cues.isNotEmpty()) finishGap(durationMs, "尾奏")
    return cues
}

@Composable
internal fun Lyrics(s: PlayerState, compact: Boolean) {
    val raw = s.verses?.lines
    val duration = s.track?.durationMs ?: 0L
    val lines = remember(raw, duration, s.lyricTranslations, s.lyricRomanization) {
        raw?.let { lyricCues(it, duration, s.lyricTranslations, s.lyricRomanization) }
    }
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
private fun SyncedLyrics(s: PlayerState, lines: List<LyricCue>, compact: Boolean) {
    val position = rememberDisplayPosition(s)
    val current by remember(position, lines) { derivedStateOf {
        val now = position()
        lines.indexOfLast { it.line.startMs <= now }
    } }
    val target = current.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = target)
    var following by remember { mutableStateOf(true) }
    var rowLag by remember { mutableFloatStateOf(0f) }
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
        val focusHeight = maxHeight * .38f
        val alignment = when (s.lyricAlignment) {
            studio.iey.theme.LyricAlignment.Left -> androidx.compose.ui.text.style.TextAlign.Left
            studio.iey.theme.LyricAlignment.Center -> androidx.compose.ui.text.style.TextAlign.Center
            studio.iey.theme.LyricAlignment.Right -> androidx.compose.ui.text.style.TextAlign.Right
        }
        val scrollSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
        LaunchedEffect(lines, target, following, s.reduced, focusHeight) {
            if (!following) return@LaunchedEffect
            val distance = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }?.offset?.toFloat()
            if (s.reduced || distance == null) {
                list.scrollToItem(target)
            } else if (abs(distance) > 1f) {
                try {
                    list.scroll {
                        var consumed = 0f
                        animate(0f, distance, animationSpec = scrollSpec) { value, _ ->
                            consumed += scrollBy(value - consumed)
                            val progress = (consumed / distance).coerceIn(0f, 1f)
                            rowLag = distance * progress * (1f - progress)
                        }
                    }
                } finally { rowLag = 0f }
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
            contentPadding = PaddingValues(top = focusHeight, bottom = maxHeight * .66f),
        ) {
            itemsIndexed(lines, key = { _, cue -> cue.sourceIndex }) { index, cue ->
                val line = cue.line
                val active = index == current
                val range = s.stream?.trialRange
                val playable = range == null || line.startMs in range.startMs..range.endMs
                Column(
                    Modifier.fillMaxWidth().graphicsLayer {
                        translationY = rowLag * ((index - target).coerceIn(-2, 3) * .18f)
                    }.testTag("lyric-line-${cue.sourceIndex}")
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
                    val readingScale = s.lyricSize.scale
                    val size = readingScale * if (compact) 26 else 34
                    val emphasis = animateFloatAsState(if (active) 1f else 0f,
                        if (s.reduced) snap() else MaterialTheme.motionScheme.defaultEffectsSpec())
                    val style = MaterialTheme.typography.headlineMedium.copy(textAlign = alignment, fontSize = size.sp,
                        lineHeight = (size * 1.25f).sp, fontWeight = FontWeight.SemiBold, lineBreak = LineBreak.Heading)
                    val softness by androidx.compose.animation.core.animateDpAsState(
                        if (following && s.lyricBlur && !s.reduced && current >= 0) when (abs(index - current)) {
                            0 -> 0.dp
                            1 -> 1.dp
                            2 -> 2.8.dp
                            else -> 4.5.dp
                        } else 0.dp, if (s.reduced) snap() else MaterialTheme.motionScheme.defaultEffectsSpec())
                    Column(Modifier.fillMaxWidth().blur(softness).graphicsLayer {
                        scaleX = .975f + .025f * emphasis.value
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(when (alignment) { androidx.compose.ui.text.style.TextAlign.Center -> .5f; androidx.compose.ui.text.style.TextAlign.Right -> 1f; else -> 0f }, .5f)
                    }) textBlock@{
                        val paragraph = Modifier.fillMaxWidth().testTag("lyric-text-${cue.sourceIndex}")
                        if (cue.gap != null) {
                            Text(cue.gap, paragraph, textAlign = alignment, style = MaterialTheme.typography.labelLarge,
                                color = lerp(ink.copy(alpha = OuterLyricAlpha), accent, emphasis.value))
                            return@textBlock
                        }
                        val timed = remember(line) { line.words.isNotEmpty() && line.words.joinToString("") { it.text } == line.text }
                        if (active && s.lyricWordTiming && timed) {
                            TimedLyricText(s, line, style, ink, accent, paragraph)
                        } else if (line.text.hasLyricText()) Text(line.text, paragraph, style = style,
                            color = lerp(ink.copy(alpha = if (abs(index - current) <= 1) .8f else OuterLyricAlpha), accent, emphasis.value))
                        if (s.lyricRomanization && line.romanization != null && line.romanization.hasLyricText()) {
                            Text(line.romanization, Modifier.fillMaxWidth().padding(top = 3.dp), textAlign = alignment, style = MaterialTheme.typography.bodyMedium,
                                fontSize = (readingScale * if (compact) 14 else 16).sp, color = lerp(ink.copy(alpha = .76f), accent, emphasis.value))
                        }
                        val translation = line.translation
                        if (s.lyricTranslations && translation != null && translation.hasLyricText() && translation.trim() != line.text.trim()) {
                            Text(translation, Modifier.fillMaxWidth().padding(top = 3.dp), textAlign = alignment, fontSize = (readingScale * if (compact) 15 else 18).sp,
                                lineHeight = (readingScale * if (compact) 20 else 24).sp,
                                color = lerp(ink.copy(alpha = .72f), accent, emphasis.value))
                        }
                    }
                }
            }
        }
        LaunchedEffect(following, list.isScrollInProgress) {
            if (!following && !list.isScrollInProgress) {
                kotlinx.coroutines.delay(4000)
                following = true
            }
        }
    }
}

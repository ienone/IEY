package studio.iey.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import studio.iey.data.LyricLine
import studio.iey.data.LocalImportLyrics
import studio.iey.data.isDeviceSong
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PlayerSettings

internal data class LyricCue(val sourceIndex: Int, val line: LyricLine, val gap: String? = null)

// The core has already identified blank spans, including hidden translations.
// The final span has no fixed end until the player knows the song length.
internal fun lyricCues(lines: List<LyricLine>, durationMs: Long, translations: Boolean, romanization: Boolean): List<LyricCue> =
    buildList {
        lines.forEachIndexed { index, line ->
            if (line.text.isNotEmpty() || translations && line.translation != null || romanization && line.romanization != null) {
                add(LyricCue(index, line))
            } else if (line.translation == null && line.romanization == null) {
                val duration = line.durationMs ?: (durationMs - line.startMs)
                if (duration < 4_000 || line.durationMs == null && isEmpty()) return@forEachIndexed
                val label = if (line.durationMs == null) "尾奏" else if (isEmpty()) "前奏" else "间奏"
                add(LyricCue(index, line.copy(durationMs = duration), label))
            }
        }
    }

// Both lyric readers sort by start time. Find the upper bound so simultaneous
// translations and repeated timestamps select the last visible cue, even after a seek.
internal inline fun <T> List<T>.cueAt(timeMs: Long, start: (T) -> Long): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (start(this[middle]) <= timeMs) low = middle + 1 else high = middle
    }
    return low - 1
}

@Composable
internal fun rememberLyricCues(s: PlayerState, romanization: Boolean): List<LyricCue>? {
    val raw = s.verses?.lines
    val duration = s.track?.durationMs ?: 0L
    val translations = s.settings.lyricTranslations
    return remember(raw, duration, translations, romanization) {
        raw?.let { lyricCues(it, duration, translations, romanization) }
    }
}

internal fun LyricCue.pauseProgress(timeMs: Long) =
    (timeMs - line.startMs).toFloat() / requireNotNull(line.durationMs)

@Composable
internal fun Lyrics(s: PlayerState, compact: Boolean, pinned: Boolean = false, centerCue: Boolean = pinned || !compact) {
    val lines = rememberLyricCues(s, s.settings.lyricRomanization)
    if (lines.isNullOrEmpty()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (lines == null && !s.lyricsFailed) LoadingLine("正在加载歌词")
            else Label(if (lines != null) "暂无歌词" else "歌词加载失败", muted = true)
            val id = s.track?.id
            val pick = LocalImportLyrics.current
            if (id != null && id.isDeviceSong && pick != null && (lines != null || s.lyricsFailed)) {
                TextButton(onClick = { pick(id) }) { Text("打开 LRC") }
            } else if (s.lyricsFailed && lines == null) {
                TextButton(onClick = { s.lyricsRetry++ }) {
                    Text("重新加载歌词")
                }
            }
        }
        return
    }
    key(s.track?.id) { SyncedLyrics(s, lines, compact, pinned, centerCue) }
}

internal fun Modifier.lyricFade(): Modifier {
    val layer = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    return layer.drawWithCache {
        val edge = minOf(.18f, 144.dp.toPx() / size.height.coerceAtLeast(1f))
        val mask = Brush.verticalGradient(
            0f to Color.Transparent, edge * .4f to Color.Black.copy(alpha = .30f),
            edge to Color.Black, 1f - edge to Color.Black,
            1f - edge * .4f to Color.Black.copy(alpha = .30f), 1f to Color.Transparent,
        )
        onDrawWithContent {
            drawContent()
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }
}

@Composable
private fun SyncedLyrics(s: PlayerState, lines: List<LyricCue>, compact: Boolean, pinned: Boolean, centered: Boolean) {
    val position = rememberDisplayPosition(s)
    val current by remember(position, lines) { derivedStateOf {
        val now = position() - s.lyricOffset
        lines.cueAt(now) { it.line.startMs }
    } }
    val share = LocalMusicLinks.current
    var excerpt by remember(lines) { mutableStateOf<Int?>(null) }
    excerpt?.let { start ->
        if (share != null) LyricExcerpt(s, share, lines, start) { excerpt = null }
    }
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
        Modifier.fillMaxWidth().heightIn(max = if (compact && !pinned) 540.dp else androidx.compose.ui.unit.Dp.Infinity).fillMaxHeight().clipToBounds()
    ) {
        val focusHeight = maxHeight * (if (centered) .5f else .38f)
        val alignment = s.settings.lyricAlignment.alignment
        val horizontal = when (alignment) {
            TextAlign.Left -> AbsoluteAlignment.Left
            TextAlign.Right -> AbsoluteAlignment.Right
            else -> Alignment.CenterHorizontally
        }
        val scrollSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
        LaunchedEffect(lines, target, following, s.settings.reduced, focusHeight, centered) {
            if (!following) return@LaunchedEffect
            fun activeRow() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
            val jump = activeRow() == null
            if (jump) list.scrollToItem(target)
            // Lazy item offsets exclude the leading padding. Center the whole measured
            // cue, including translations, and recalculate when wrapping changes.
            snapshotFlow { activeRow()?.size }.filterNotNull().collectLatest { height ->
                // A translation toggle can change the row height during layout. Avoid
                // re-entering measurement from that same snapshot notification.
                withFrameNanos { }
                val offset = if (centered) height / 2 else 0
                val distance = (activeRow()?.offset ?: return@collectLatest) + offset.toFloat()
                if (abs(distance) <= 1f) return@collectLatest
                if (s.settings.reduced || jump) {
                    list.scrollToItem(target, offset)
                    return@collectLatest
                }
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
        val rowShape = remember { RoundedCornerShape(12.dp) }
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(browse).lyricFade(),
            state = list,
            contentPadding = PaddingValues(top = focusHeight, bottom = if (centered) focusHeight else maxHeight * .66f),
        ) {
            itemsIndexed(lines, key = { _, cue -> cue.sourceIndex }) { index, cue ->
                val line = cue.line
                val active = index == current
                val range = s.stream?.trialRange
                val seekTime = (line.startMs + s.lyricOffset).coerceAtLeast(0)
                val playable = range == null || seekTime in range.startMs..range.endMs
                Column(
                    Modifier.fillMaxWidth().graphicsLayer {
                        clip = true
                        shape = rowShape
                        translationY = rowLag * ((index - target).coerceIn(-2, 3) * .18f)
                    }
                        .combinedClickable(enabled = playable, role = Role.Button, onClickLabel = "定位到这句",
                            onLongClickLabel = if (share != null && cue.gap == null) "选取歌词" else null,
                            onLongClick = if (share != null && cue.gap == null) ({ excerpt = index }) else null) {
                            s.seekMs(seekTime)
                            following = true
                        }
                        .semantics { selected = active }
                        .padding(horizontal = if (pinned) 18.dp else 2.dp, vertical = if (pinned) 21.dp else if (compact) 6.dp else 10.dp),
                    horizontalAlignment = horizontal,
                ) {
                    // Sidebar contrast is independent of the shared distance blur.
                    val strength = if (pinned && following && current >= 0)
                        (1f - (abs(index - current) - 1).coerceAtLeast(0) * .09f).coerceAtLeast(.78f)
                    else 1f
                    val ink = MaterialTheme.colorScheme.onSurface
                    val accent = MaterialTheme.colorScheme.primary
                    // Measure the words at their reading size so inactive lines use the full column.
                    val readingScale = s.settings.lyricSize.scale
                    val emphasis = animateFloatAsState(if (active) 1f else 0f,
                        if (s.settings.reduced) snap() else MaterialTheme.motionScheme.defaultEffectsSpec())
                    val style = lyricHeadlineStyle(s.settings, compact, pinned)
                    val softness by androidx.compose.animation.core.animateDpAsState(
                        if (following && s.settings.lyricBlur && !s.settings.reduced && current >= 0) when (abs(index - current)) {
                            0 -> 0.dp
                            1 -> .75.dp
                            2 -> 1.25.dp
                            else -> 1.75.dp
                        } else 0.dp, if (s.settings.reduced) snap() else MaterialTheme.motionScheme.defaultEffectsSpec())
                    // Keep the full row tappable, but blur only the text bounds. Leave
                    // six dp inside the layer so soft edges have room on both sides.
                    Column(Modifier.blur(softness).padding(horizontal = 6.dp).graphicsLayer {
                        scaleX = .975f + .025f * emphasis.value
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(when (alignment) { TextAlign.Center -> .5f; TextAlign.Right -> 1f; else -> 0f }, .5f)
                    }, horizontalAlignment = horizontal) textBlock@{
                        val paragraph = Modifier
                        if (cue.gap != null) {
                            MusicalPause(cue.gap, paragraph.fillMaxWidth(), alignment, readingScale,
                                ink.copy(alpha = OuterLyricAlpha * strength), accent) {
                                if (active) cue.pauseProgress(position() - s.lyricOffset) else -1f
                            }
                            return@textBlock
                        }
                        val timed = remember(line) { line.words.isNotEmpty() && line.words.joinToString("") { it.text } == line.text }
                        if (active && s.settings.lyricWordTiming && timed) {
                            TimedLyricText(s, line, style, ink, accent, paragraph)
                        } else if (line.text.isNotEmpty()) Text(line.text, paragraph, style = style,
                            color = lerp(ink.copy(alpha = if (abs(index - current) <= 1) .8f else OuterLyricAlpha * strength), accent, emphasis.value))
                        LyricDetails(s.settings, compact, line.romanization,
                            line.translation?.takeIf { s.settings.lyricTranslations && it.trim() != line.text.trim() },
                            ink, accent, emphasis.value, pinned, strength)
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

@Composable
internal fun MusicalPause(label: String, modifier: Modifier, alignment: TextAlign, scale: Float,
    muted: Color, accent: Color, progress: () -> Float) {
    // Read the playhead during drawing so pauses and seeks need no independent clock.
    Canvas(modifier.height((24 * scale).dp), contentDescription = label) {
        val radius = (4 * scale).dp.toPx()
        val step = radius * 3.5f
        val middle = when (alignment) {
            TextAlign.Left -> step + radius
            TextAlign.Right -> size.width - step - radius
            else -> center.x
        }
        val elapsed = progress()
        repeat(3) { i ->
            val light = if (elapsed < 0f) 0f else (1f + (elapsed * 3f - i) * 3f).coerceIn(0f, 1f)
            drawCircle(lerp(muted, accent, light), radius, Offset(middle + (i - 1) * step, center.y))
        }
    }
}

@Composable
internal fun lyricHeadlineStyle(settings: PlayerSettings, compact: Boolean, pinned: Boolean): androidx.compose.ui.text.TextStyle {
    val size = settings.lyricSize.scale * if (pinned) 21 else if (compact) 26 else 34
    return MaterialTheme.typography.headlineMedium.copy(textAlign = settings.lyricAlignment.alignment, fontSize = size.sp,
        lineHeight = (size * if (pinned) 1.38f else 1.25f).sp, fontWeight = FontWeight.SemiBold, lineBreak = LineBreak.Heading).multilingual()
}

@Composable
internal fun LyricDetails(settings: PlayerSettings, compact: Boolean, reading: String?, translation: String?,
    ink: Color, accent: Color, emphasis: Float, pinned: Boolean = false, strength: Float = 1f,
    modifier: Modifier = Modifier) {
    val scale = settings.lyricSize.scale
    val alignment = settings.lyricAlignment.alignment
    val detail = modifier.padding(top = 3.dp)
    val opacity = if (settings.dark) .66f else .74f
    fun color(alpha: Float) = lerp(ink.copy(alpha = alpha * strength), accent, emphasis)
    if (settings.lyricRomanization && !reading.isNullOrBlank())
        Text(reading, detail, textAlign = alignment, color = color(opacity - .03f), style = MaterialTheme.typography.bodyMedium.multilingual(),
            fontSize = (scale * if (pinned) 13 else if (compact) 14 else 16).sp, lineHeight = (scale * 20).sp)
    if (settings.lyricTranslations && !translation.isNullOrBlank())
        Text(translation, detail, textAlign = alignment, color = color(opacity), style = MaterialTheme.typography.bodyLarge.multilingual(),
            fontSize = (scale * if (pinned) 14 else if (compact) 15 else 18).sp,
            lineHeight = (scale * if (compact) 20 else 24).sp)
}

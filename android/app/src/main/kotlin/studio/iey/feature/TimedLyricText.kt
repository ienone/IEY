package studio.iey.feature

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import studio.iey.data.LyricLine
import studio.iey.data.WordTiming
import studio.iey.navigation.PlayerState

private data class TextRun(val box: Rect, val rtl: Boolean)
private data class TimedRun(val word: WordTiming, val runs: List<TextRun>, val width: Float)

private fun TextLayoutResult.wordRuns(words: List<WordTiming>): List<TimedRun> {
    var offset = 0
    return words.map { word ->
        val runs = mutableListOf<TextRun>()
        for (i in offset until offset + word.text.length) {
            val box = getBoundingBox(i)
            if (box.isEmpty) continue
            val rtl = getBidiRunDirection(i) == ResolvedTextDirection.Rtl
            val last = runs.lastOrNull()
            if (last != null && last.rtl == rtl && last.box.top == box.top &&
                last.box.left <= box.right + 1 && box.left <= last.box.right + 1) {
                runs[runs.lastIndex] = TextRun(Rect(minOf(last.box.left, box.left), box.top,
                    maxOf(last.box.right, box.right), box.bottom), rtl)
            } else runs.add(TextRun(box, rtl))
        }
        offset += word.text.length
        TimedRun(word, runs, runs.sumOf { it.box.width.toDouble() }.toFloat())
    }
}

@Composable
internal fun TimedLyricText(s: PlayerState, line: LyricLine, textStyle: TextStyle,
    ink: Color, accent: Color, modifier: Modifier) {
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val display = rememberDisplayPosition(s)
    val positionMs = { display() - s.lyricOffset }
    val smooth = s.playing && !s.reduced && studio.iey.theme.LocalVisualActivity.current
    val clock = remember(line) { Animatable(positionMs().toFloat()) }
    val frames = textAnimationContext()
    LaunchedEffect(s, line, smooth, frames) {
        if (!smooth) return@LaunchedEffect
        val end = line.words.maxOf { it.startMs + it.durationMs }
        val interval = if (s.audio == null) 1000 else 200
        withContext(frames) {
            snapshotFlow { positionMs() }.collectLatest { position ->
                clock.snapTo(position.toFloat())
                val until = minOf(position + interval, end)
                if (until > position) clock.animateTo(until.toFloat(),
                    tween((until - position).toInt(), easing = LinearEasing))
            }
        }
    }
    val reduced = s.reduced
    Text(line.text, modifier.drawWithCache {
        val result = layout?.takeIf { it.layoutInput.text.text == line.text }
        val words = result?.wordRuns(line.words).orEmpty()
        val mask = Path()
        onDrawWithContent {
            drawContent()
            if (result == null) return@onDrawWithContent
            val time = if (smooth) clock.value else positionMs().toFloat()
            mask.reset()
            for ((word, runs, width) in words) {
                if (time < word.startMs) continue
                val amount = if (reduced || word.durationMs == 0L) 1f
                    else ((time - word.startMs) / word.durationMs).coerceIn(0f, 1f)
                var remaining = width * amount
                for ((box, rtl) in runs) {
                    if (remaining <= 0) break
                    val shown = remaining.coerceAtMost(box.width)
                    mask.addRect(if (rtl) box.copy(left = box.right - shown) else box.copy(right = box.left + shown))
                    remaining -= shown
                }
            }
            if (!mask.isEmpty) clipPath(mask) { drawText(result, color = accent) }
        }
    }, color = ink, style = textStyle, onTextLayout = { layout = it })
}

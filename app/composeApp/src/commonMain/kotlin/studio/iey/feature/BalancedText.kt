package studio.iey.feature

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

@Composable
internal fun BalancedText(
    text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier,
    minLines: Int = 1, maxLines: Int = Int.MAX_VALUE,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val fullWidth = constraints.maxWidth.coerceAtLeast(1)
        val width = remember(text, style, fullWidth, maxLines, measurer) {
            fun layout(px: Int) = measurer.measure(text, style, constraints = Constraints(maxWidth = px))
            val full = layout(fullWidth)
            val count = full.lineCount
            if (count !in 2..maxLines || full.getLineRight(count - 1) - full.getLineLeft(count - 1) >= fullWidth * .55f) {
                fullWidth
            } else {
                // Share the text between its existing lines when the last line contains only a few glyphs.
                var low = fullWidth / 2
                var high = fullWidth
                while (high - low > 2) {
                    val middle = (high + low) / 2
                    if (layout(middle).lineCount > count) low = middle else high = middle
                }
                high
            }
        }
        Text(text, Modifier.width(with(LocalDensity.current) { width.toDp() }), style = style, color = color,
            minLines = minLines, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

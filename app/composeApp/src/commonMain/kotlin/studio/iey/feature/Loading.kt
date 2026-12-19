package studio.iey.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.iey.theme.loadingAnimationEnabled

// Spend the first frames of a tab fade composing the shelves in reading order.
// Once visible, keep them mounted through reversals and subsequent recompositions.
@Composable
internal fun rememberShelfStage(defer: Boolean, waitForChart: Boolean = false): Int {
    var stage by remember { mutableIntStateOf(if (defer) 0 else 2) }
    if (stage < 2) LaunchedEffect(Unit) {
        // The wide chart first mounts its tabs, then the podium. Avoid starting
        // the artwork carousel on either of those frames.
        if (waitForChart) repeat(2) { withFrameNanos { } }
        withFrameNanos { stage = 1 }
        withFrameNanos { stage = 2 }
    }
    return stage
}

@Composable
internal fun BusyIndicator(modifier: Modifier = Modifier, strokeWidth: Dp = 2.dp,
    color: Color = MaterialTheme.colorScheme.primary) {
    if (loadingAnimationEnabled) CircularProgressIndicator(modifier, color, strokeWidth)
    else Symbol(Glyph.Timer, modifier.progressSemantics(), color)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LoadingMark(color: Color = MaterialTheme.colorScheme.primary) {
    val size = Modifier.size(40.dp)
    if (loadingAnimationEnabled) LoadingIndicator(modifier = size, color = color)
    else Symbol(Glyph.Timer, size.progressSemantics(), color)
}

@Composable
internal fun LoadingLine(label: String) {
    Row(Modifier.heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (loadingAnimationEnabled) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Label(label, muted = true)
    }
}

// A placeholder is one accessible progress item. Paint its bars in a single
// pass so loading a shelf needs no nested layout or width subcomposition.
internal fun DrawScope.block(color: Color, x: Dp, y: Dp, width: Dp, height: Dp, radius: Dp) {
    if (width <= 0.dp) return
    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - (x + width).toPx() else x.toPx()
    drawRoundRect(color, Offset(left, y.toPx()), Size(width.toPx(), height.toPx()), CornerRadius(radius.toPx()))
}

@Composable
internal fun LoadingTracks(label: String, count: Int = 3) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(Modifier.fillMaxWidth().height(58.dp * count).progressSemantics().semantics { contentDescription = label }) {
        val width = size.width.toDp() - 72.dp
        repeat(count) { index ->
            val top = 58.dp * index
            block(color, 10.dp, top + 9.dp, 40.dp, 40.dp, 10.dp)
            block(color, 62.dp, top + 16.dp, width * (.64f - index % 3 * .09f), 11.dp, 6.dp)
            block(color, 62.dp, top + 33.dp, width * .31f, 8.dp, 6.dp)
        }
    }
}

@Composable
internal fun LoadingPlaylistShelf(label: String, side: Dp) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(Modifier.fillMaxWidth().height(side + 56.dp).clipToBounds()
        .progressSemantics().semantics { contentDescription = label }) {
        val step = side + PlaylistGap
        repeat((size.width.toDp() / step).toInt() + 1) { index ->
            val left = step * index
            block(color, left, 0.dp, side, side, 14.dp)
            block(color, left + 4.dp, side + 10.dp, side * .75f, 12.dp, 6.dp)
            block(color, left + 4.dp, side + 32.dp, side * .35f, 9.dp, 5.dp)
        }
    }
}

@Composable
internal fun LoadingCarousel(label: String, cardWidth: Dp, height: Dp) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    val caption = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f)
    Canvas(Modifier.fillMaxWidth().height(height).clipToBounds()
        .progressSemantics().semantics { contentDescription = label }) {
        val step = cardWidth + 8.dp
        val inner = cardWidth - 32.dp
        repeat((size.width.toDp() / step).toInt() + 1) { index ->
            val left = step * index
            block(color, left, 0.dp, cardWidth, height, 19.dp)
            val start = left + 16.dp
            block(caption, start, size.height.toDp() - 42.dp, inner * .62f, 12.dp, 6.dp)
            block(caption, start, size.height.toDp() - 24.dp, inner * .35f, 8.dp, 4.dp)
        }
    }
}

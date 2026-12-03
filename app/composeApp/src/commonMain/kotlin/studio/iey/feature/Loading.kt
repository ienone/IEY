package studio.iey.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
internal fun LoadingLine(label: String) {
    Row(Modifier.heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (loadingAnimationEnabled) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Label(label, muted = true)
    }
}

@Composable
internal fun LoadingTracks(label: String, count: Int = 3) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.fillMaxWidth().progressSemantics().semantics { contentDescription = label }) {
        repeat(count) { index ->
            Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.size(40.dp).background(color, RoundedCornerShape(10.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.fillMaxWidth(.64f - (index % 3) * .09f).height(11.dp).background(color, shape))
                    Spacer(Modifier.fillMaxWidth(.31f).height(8.dp).background(color, shape))
                }
            }
        }
    }
}

@Composable
internal fun LoadingCarousel(label: String, cardWidth: Dp, height: Dp) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    BoxWithConstraints(Modifier.fillMaxWidth().height(height).clipToBounds()
        .progressSemantics().semantics { contentDescription = label }) {
        val count = (maxWidth / (cardWidth + 8.dp)).toInt() + 1
        Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(count) {
                Column(Modifier.width(cardWidth).fillMaxHeight().background(color, RoundedCornerShape(19.dp))
                    .padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
                    val caption = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f)
                    Spacer(Modifier.fillMaxWidth(.62f).height(12.dp).background(caption, RoundedCornerShape(6.dp)))
                    Spacer(Modifier.fillMaxWidth(.35f).height(8.dp).background(caption, RoundedCornerShape(4.dp)))
                }
            }
        }
    }
}

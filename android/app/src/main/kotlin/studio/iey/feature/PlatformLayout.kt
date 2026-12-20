package studio.iey.feature

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.CornerRounding
import androidx.compose.foundation.shape.MorphPolygonShape
import androidx.compose.foundation.shape.PolygonShape
import androidx.compose.ui.text.style.LineHeightStyle

// Lists of compact tracks, variable-height replies and artwork-heavy shelves have different
// costs per viewport. Keep the policy on the layout, even when navigation restores its state.
internal enum class ListContent { Tracks, Comments, Shelves }

private val trackWindow = LazyLayoutCacheWindow(aheadFraction = .4f, behindFraction = .12f)
private val commentWindow = LazyLayoutCacheWindow(ahead = 160.dp, behind = 64.dp)
private val shelfWindow = LazyLayoutCacheWindow(ahead = 96.dp, behind = 0.dp)

@Composable
internal fun ContentList(
    modifier: Modifier = Modifier,
    state: LazyListState,
    kind: ListContent,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(modifier = modifier, state = state, contentPadding = contentPadding,
        horizontalAlignment = horizontalAlignment, verticalArrangement = verticalArrangement,
        cacheWindow = when (kind) {
            ListContent.Tracks -> trackWindow
            ListContent.Comments -> commentWindow
            ListContent.Shelves -> shelfWindow
        }, content = content)
}

internal fun thresholdStateOf(test: () -> Boolean) = computedStateOf(calculation = test)

private val chipLayout = FlexBoxConfig { wrap(FlexWrap.Wrap); columnGap(8.dp) }

@Composable
internal fun ChipRow(content: @Composable () -> Unit) {
    FlexBox(config = chipLayout) { content() }
}

@Composable
internal fun playingCoverShape(progress: State<Float>): Shape = remember(progress) {
    MorphPolygonShape(
        start = PolygonShape.rectangle(),
        end = PolygonShape.star(numPoints = 7, innerRadiusRatio = .82f,
            outerRounding = CornerRounding.fraction(.5f)),
        progress = { progress.value.coerceIn(0f, 1f) },
    )
}

private val perLine = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.Both,
    mode = LineHeightStyle.Mode.PerLine)

internal fun TextStyle.multilingual() = copy(lineHeightStyle = perLine)

internal val overlayDialog = DialogProperties(usePlatformDefaultWidth = false, blurBehindRadius = 12.dp)

@Composable
internal fun SnapshotVisibility(
    visible: Boolean, modifier: Modifier, enter: EnterTransition, exit: ExitTransition, content: @Composable () -> Unit,
) {
    CapturedAnimatedVisibility(visible, modifier, enter = enter, exit = exit, content = content)
}

@Composable
internal fun EmoticonGrid(item: @Composable (String, String) -> Unit) {
    Grid(config = { repeat(6) { column(44.dp) } }) {
        for ((name, symbol) in emoticons) item(name, symbol)
    }
}

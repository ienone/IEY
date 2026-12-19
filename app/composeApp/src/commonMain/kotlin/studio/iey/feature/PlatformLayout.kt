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

// Lists of compact tracks, variable-height replies and artwork-heavy shelves have different
// costs per viewport. Keep the policy on the layout, even when navigation restores its state.
internal enum class ListContent { Tracks, Comments, Shelves }

@Composable
internal expect fun ContentList(
    modifier: Modifier = Modifier,
    state: LazyListState,
    kind: ListContent,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
)

internal expect fun thresholdStateOf(test: () -> Boolean): State<Boolean>

@Composable
internal expect fun ChipRow(content: @Composable () -> Unit)

@Composable
internal expect fun playingCoverShape(progress: State<Float>): Shape

internal expect fun TextStyle.multilingual(): TextStyle

internal expect val overlayDialog: DialogProperties

@Composable
internal expect fun SnapshotVisibility(
    visible: Boolean, modifier: Modifier, enter: EnterTransition, exit: ExitTransition, content: @Composable () -> Unit,
)

@Composable
internal expect fun EmoticonGrid(item: @Composable (String, String) -> Unit)

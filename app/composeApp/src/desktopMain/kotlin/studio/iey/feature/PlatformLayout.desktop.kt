@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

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
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.*
import androidx.compose.ui.graphics.Matrix
import androidx.graphics.shapes.Morph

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
        horizontalAlignment = horizontalAlignment, verticalArrangement = verticalArrangement, content = content)
}

internal fun thresholdStateOf(test: () -> Boolean) = derivedStateOf(test)

@Composable
internal fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

private val coverMorph by lazy { Morph(MaterialShapes.Square, MaterialShapes.Cookie7Sided) }

@Composable
internal fun playingCoverShape(progress: State<Float>): Shape = remember(progress) {
    GenericShape { size, _ ->
        val path = coverMorph.toPath(progress.value.coerceIn(0f, 1f))
        path.transform(Matrix().apply { scale(size.width, size.height) })
        addPath(path)
    }
}

internal fun TextStyle.multilingual() = this

internal val overlayDialog = DialogProperties(usePlatformDefaultWidth = false)

@Composable
internal fun SnapshotVisibility(
    visible: Boolean, modifier: Modifier, enter: EnterTransition, exit: ExitTransition, content: @Composable () -> Unit,
) {
    AnimatedVisibility(visible, modifier, enter = enter, exit = exit) { content() }
}

@Composable
internal fun EmoticonGrid(item: @Composable (String, String) -> Unit) {
    for (row in emoticons.entries.chunked(6)) Row {
        for ((name, symbol) in row) item(name, symbol)
    }
}

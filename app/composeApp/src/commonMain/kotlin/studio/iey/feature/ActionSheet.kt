@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package studio.iey.feature

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch

@Composable
internal expect fun SheetBack(onBack: () -> Unit)

@Composable
internal fun ActionSheet(
    close: () -> Unit,
    back: (() -> Unit)? = null,
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = close, sheetState = state, sheetMaxWidth = sheetMaxWidth,
        containerColor = containerColor, contentColor = contentColor, scrimColor = scrimColor) {
        SheetBack {
            if (back != null) back() else scope.launch {
                state.hide()
                if (!state.isVisible) close()
            }
        }
        content()
    }
}

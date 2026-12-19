package studio.iey.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

@Composable
internal actual fun rememberReaction(id: Any, selected: Boolean, color: Color, offset: Dp, click: () -> Unit) =
    Reaction(Modifier, click)

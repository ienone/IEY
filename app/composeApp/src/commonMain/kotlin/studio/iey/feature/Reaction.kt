package studio.iey.feature

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val LocalReducedMotion = compositionLocalOf { false }

internal class Reaction(val effect: Modifier, val click: () -> Unit)

@Composable
internal expect fun rememberReaction(
    id: Any,
    selected: Boolean,
    color: Color,
    offset: Dp = 0.dp,
    click: () -> Unit,
): Reaction

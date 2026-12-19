package studio.iey.feature

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

internal val LocalReducedMotion = compositionLocalOf { false }

internal class Reaction(val effect: Modifier, val click: () -> Unit)

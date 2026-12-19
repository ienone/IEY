@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package studio.iey.feature

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal actual fun IeySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChangeFinished: (() -> Unit)?,
    colors: SliderColors,
    interactionSource: MutableInteractionSource,
    thumb: @Composable (SliderState) -> Unit,
    track: @Composable (SliderState) -> Unit,
) {
    val state = remember(valueRange) { SliderState(value, trackRange = valueRange) }
    state.value = value
    Slider(state, onValueChange, modifier, onValueChangeFinished = onValueChangeFinished,
        colors = colors, interactionSource = interactionSource, thumb = thumb, track = track)
}

@Composable
internal actual fun ChoiceMenuItem(selected: Boolean, text: @Composable () -> Unit, onClick: () -> Unit,
    modifier: Modifier, leadingIcon: (@Composable () -> Unit)?) {
    SelectableDropdownMenuItem(selected = selected, text = text, onClick = onClick, shapes = MenuDefaults.itemShapes(),
        modifier = modifier.heightIn(min = 48.dp), leadingIcon = leadingIcon,
        selectedLeadingIcon = { SegmentedButtonDefaults.ActiveIcon() })
}

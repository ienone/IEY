package studio.iey.feature

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import studio.iey.navigation.editingPlaybackText

@Composable
internal fun rememberListFilter(key: Any?): MutableState<TextFieldValue> {
    // Save the last displayed selection. The field sends a collapsed cursor while detaching.
    val saved = rememberSaveable(key, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val input = remember(saved) { mutableStateOf(saved.value) }
    val displayed = input.value
    SideEffect { saved.value = displayed }
    return input
}

@Composable
internal fun RestoreList(route: String, input: MutableState<TextFieldValue>, apply: (TrackOrder, Boolean) -> Unit) {
    RestoreSource { source ->
        val parts = source.removePrefix("$route/").split('/', limit = 2)
        val order = TrackOrder.entries.find { it.name == parts.first() } ?: TrackOrder.Original
        val query = if (source.startsWith("$route/")) parts.getOrNull(1).orEmpty() else ""
        input.value = TextFieldValue(query)
        apply(order, query.isNotBlank() || order != TrackOrder.Original)
    }
}

@Composable
internal fun ListFilter(input: MutableState<TextFieldValue>, modifier: Modifier,
    hint: String = "查找歌名、歌手或专辑", exitLabel: String = "退出查找", exit: (() -> Unit)? = null) {
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    OutlinedTextField(input.value, { input.value = it }, modifier.focusRequester(focus).editingPlaybackText(),
        singleLine = true, shape = CircleShape, placeholder = { Label(hint) },
        colors = if (exit == null) OutlinedTextFieldDefaults.colors() else OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent),
        leadingIcon = {
            if (exit == null) Symbol(Glyph.Search)
            else Action(Glyph.Back, exitLabel, { input.value = TextFieldValue(); exit() }, ActionTone.Ghost, size = 48.dp)
        },
        trailingIcon = if (input.value.text.isEmpty()) null else ({
            Action(Glyph.Close, "清除搜索词", { input.value = TextFieldValue(); focus.requestFocus() }, ActionTone.Ghost, size = 48.dp)
        }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { manager.clearFocus() }))
    // The persistent playlist toolbar also opens for sorting. Leave its keyboard closed.
    if (exit != null) LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
internal fun <T> SortMenu(value: T, options: List<T>, label: (T) -> String, select: (T) -> Unit,
    button: @Composable (() -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        button { open = true }
        IeyMenu(open, { open = false }) {
            options.forEach { option ->
                ChoiceMenuItem(selected = value == option, text = { Text(label(option)) },
                    onClick = { select(option); open = false })
            }
        }
    }
}

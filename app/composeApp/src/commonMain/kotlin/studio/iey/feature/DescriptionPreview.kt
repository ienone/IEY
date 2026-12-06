package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun DescriptionPreview(
    title: String,
    text: String,
    maxLines: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    var clipped by remember(text) { mutableStateOf(false) }
    var open by rememberSaveable(text) { mutableStateOf(false) }
    Text(text, modifier, style = style, color = color, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, onTextLayout = { clipped = it.hasVisualOverflow })
    if (clipped) TextButton(onClick = { open = true }) { Text("完整简介") }
    if (!open) return

    val close = { open = false }
    val body: @Composable () -> Unit = {
        SelectionContainer {
            Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge, lineHeight = 27.sp,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
    if (LocalMobileUi.current && !LocalSpaciousWindow.current) {
        DetailOptions(title, "关闭", close, content = body)
    } else {
        val height = minOf(720.dp, LocalWindowInfo.current.containerDpSize.height * .78f)
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                Modifier.padding(horizontal = 24.dp).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = height),
                shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(bottom = 28.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        Action(Glyph.Close, "关闭", close, ActionTone.Ghost)
                    }
                    Box(Modifier.weight(1f, fill = false).padding(horizontal = 28.dp)
                        .verticalScroll(rememberScrollState())) { body() }
                }
            }
        }
    }
}

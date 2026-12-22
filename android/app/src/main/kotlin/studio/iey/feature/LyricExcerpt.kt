package studio.iey.feature

import studio.iey.bindings.MusicLinkKind
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import studio.iey.data.*
import studio.iey.navigation.PlayerState

internal fun excerptText(song: TrackSummary, lines: List<LyricCue>, selected: Set<Int>, translated: Boolean) =
    buildList {
        lines.forEachIndexed { index, cue ->
            if (index in selected && cue.gap == null) {
                val original = cue.line.text.trim()
                val text = original.ifBlank { cue.line.translation ?: cue.line.romanization.orEmpty() }
                add(text)
                if (translated) cue.line.translation?.trim()?.takeIf { it.isNotEmpty() && it != text }?.let(::add)
            }
        }
        add("")
        add("《${song.name}》 ${song.artist}".trim())
        if (!song.id.isDeviceSong) add(MusicLinkKind.SONG.url(song.id))
    }.joinToString("\n")

@Composable
internal fun LyricExcerpt(s: PlayerState, share: MusicLinkAction, lines: List<LyricCue>, start: Int, close: () -> Unit) {
    val song = s.track ?: return
    var selected by remember { mutableStateOf(setOf(start)) }
    var translated by remember { mutableStateOf(s.settings.lyricTranslations) }
    AlertDialog(onDismissRequest = close, title = { Text("已选 ${selected.size} 句") }, text = {
        Column {
            if (lines.any { !it.line.translation.isNullOrBlank() }) {
                FilterChip(translated, { translated = !translated }, label = { Text("附上翻译") })
            }
            LazyColumn(Modifier.heightIn(max = 360.dp), state = rememberLazyListState((start - 1).coerceAtLeast(0))) {
                itemsIndexed(lines) { index, cue ->
                    if (cue.gap == null) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(index in selected, role = Role.Checkbox) {
                        selected = if (it) selected + index else selected - index
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(index in selected, null)
                        Text(cue.line.text.ifBlank { cue.line.translation ?: cue.line.romanization.orEmpty() },
                            Modifier.padding(10.dp))
                    }
                }
            }
        }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } }, confirmButton = {
        Button(enabled = selected.isNotEmpty(), onClick = {
            share.excerpt(s, excerptText(song, lines, selected, translated), song.name)
            close()
        }) { Text("分享歌词") }
    })
}

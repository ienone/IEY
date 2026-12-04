package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.iey.navigation.PlayerState
import studio.iey.navigation.PlaylistDraft

@Composable
internal fun CreatePlaylistDialog(s: PlayerState, draft: PlaylistDraft) {
    val scope = rememberCoroutineScope()
    val focus = remember(draft) { FocusRequester() }
    val close = { if (!draft.saving) s.playlistDraft = null }
    val submit = { scope.launch { s.createPlaylist(draft) }; Unit }
    val enabled = draft.name.isNotBlank() && s.account != null && !draft.saving
    AlertDialog(onDismissRequest = close, modifier = Modifier.testTag("create-playlist"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("新建歌单")
                draft.destination?.let {
                    Label("《${it.song.name}》将加入新歌单", MaterialTheme.typography.bodyMedium, muted = true, maxLines = 3)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft.name, { draft.name = it; draft.error = null },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("new-playlist-name"),
                    label = { Text("歌单名称") }, singleLine = true, enabled = !draft.saving,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (enabled) submit() }),
                    isError = draft.error != null,
                    supportingText = draft.error?.let { message -> { Text(message) } })
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(draft.privateList, enabled = !draft.saving, role = Role.Switch) {
                    draft.privateList = it
                }.heightIn(min = 56.dp).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("仅自己可见", style = MaterialTheme.typography.bodyLarge)
                        Label(if (draft.privateList) "私密歌单" else "公开歌单", MaterialTheme.typography.bodySmall, muted = true)
                    }
                    Switch(draft.privateList, onCheckedChange = null, enabled = !draft.saving)
                }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !draft.saving) { Text("取消") } },
        confirmButton = {
            Button(onClick = submit, enabled = enabled) {
                if (draft.saving) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (draft.destination == null) "创建" else "创建并收藏")
            }
        })
    LaunchedEffect(draft) { focus.requestFocus() }
}

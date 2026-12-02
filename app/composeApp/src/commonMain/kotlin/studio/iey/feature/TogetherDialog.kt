package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.iey.data.artist
import studio.iey.navigation.PlayerState
import studio.iey.navigation.RoomInvitation
import studio.iey.navigation.TogetherSession

@Composable
internal fun TogetherDialog(s: PlayerState, session: TogetherSession) {
    val scope = rememberCoroutineScope()
    val share = LocalMusicLinks.current
    val owner = s.account?.id
    val room = session.room
    var link by rememberSaveable { mutableStateOf("") }
    var joining by rememberSaveable { mutableStateOf(false) }
    val invitation = remember(link) { RoomInvitation.parse(link) }
    LaunchedEffect(owner) { if (owner != null) session.refresh() }
    AlertDialog(onDismissRequest = { session.visible = false }, icon = { Symbol(Glyph.Together) },
        title = { Text("一起听") }, text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (room != null) {
                    s.track?.let { song ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Artwork(song.sleeve, Modifier.size(52.dp), radius = 10.dp)
                            Column {
                                Label(song.name, MaterialTheme.typography.titleMedium, maxLines = 2)
                                Label(song.artist, muted = true)
                            }
                        }
                    }
                    Text(if (room.members.isEmpty()) "等待好友加入" else room.members.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium)
                } else if (joining) {
                    OutlinedTextField(link, { link = it }, modifier = Modifier.fillMaxWidth(), label = { Text("网易云一起听邀请链接") },
                        minLines = 2, maxLines = 4, isError = link.isNotBlank() && invitation == null,
                        supportingText = if (link.isNotBlank() && invitation == null) {{ Text("请粘贴含房间号和邀请人信息的完整链接") }} else null)
                } else Text("创建房间邀请好友，或粘贴好友的邀请链接。进房后，双方都可以切歌、暂停和调整进度。")
                session.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (session.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, confirmButton = {
            if (room != null && owner != null && share != null) Button(onClick = { share.invite(s, RoomInvitation(room.id, owner).url()) }) {
                Text(if (share.copy) "复制邀请链接" else "邀请好友")
            } else Button(onClick = { scope.launch { session.enter(if (joining) invitation else null) } },
                enabled = owner != null && !session.busy && (!joining || invitation != null)) {
                Text(if (joining) "加入房间" else "创建房间")
            }
        }, dismissButton = {
            if (room == null) TextButton(enabled = !session.busy, onClick = { joining = !joining }) {
                Text(if (joining) "返回" else "我有邀请链接")
            } else TextButton(enabled = !session.busy, onClick = { scope.launch { session.leave() } }) { Text("退出房间") }
        })
}

package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState
import studio.iey.navigation.request

@Composable
internal fun PlaylistManager(s: PlayerState, initial: PlaylistDetail, close: () -> Unit) {
    val id = initial.summary.id
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.summary.name) }
    var description by remember { mutableStateOf(initial.description.orEmpty()) }
    var tracks by remember { mutableStateOf(initial.tracks) }
    var original by remember { mutableStateOf(initial.tracks) }
    var selected by remember { mutableStateOf(emptySet<ULong>()) }
    var songs by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val complete = original.size >= initial.totalTracks
    LaunchedEffect(songs, retry) {
        if (!songs || complete) return@LaunchedEffect
        failed = false
        request({
            val all = initial.tracks.toMutableList()
            while (all.size < initial.totalTracks) {
                val page = s.repository.playlistPage(id, initial, all.size, 500)
                check(page.totalTracks == initial.totalTracks && page.tracks.isNotEmpty())
                all.addAll(page.tracks)
            }
            all.toList()
        }, { original = it; tracks = it }, { failed = true })
    }
    fun submit(deleting: Boolean = false, action: suspend PlaylistManagement.(ULong) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { if (s.managePlaylist(id, deleting, action)) close() else failed = true }
            finally { busy = false; confirm = null }
        }
    }
    var copying by remember { mutableStateOf(false) }
    if (copying) {
        CopyTracksDialog(s, tracks.map { it.id }.filter { it in selected }, id) { copying = false }
        return
    }
    val pending = confirm
    if (pending != null) {
        AlertDialog(onDismissRequest = { if (!busy) confirm = null },
            title = { Text(if (pending == "delete") "删除《${initial.summary.name}》？" else "移除选中的 ${selected.size} 首歌曲？") },
            text = { Text("更改将同步到网易云音乐。") },
            dismissButton = { TextButton(onClick = { confirm = null }, enabled = !busy) { Text("取消") } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                if (pending == "delete") submit(true) { deleteList(it, id) }
                else submit { editTracks(it, id, TrackEdit.Remove, selected.toList()) }
            }) { Text(if (pending == "delete") "删除" else "移除", color = MaterialTheme.colorScheme.error) } })
        return
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("管理歌单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ConnectedButtonGroup(listOf("资料", "曲目"), if (songs) 1 else 0) { if (!busy) songs = it == 1 }
                if (!songs) {
                    OutlinedTextField(name, { name = it }, label = { Text("歌单名称") }, enabled = !busy, singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("简介") }, enabled = !busy, maxLines = 5)
                    TextButton(onClick = { confirm = "delete" }, enabled = !busy) {
                        Text("删除歌单", color = MaterialTheme.colorScheme.error)
                    }
                } else if (!complete) {
                    StatusLine(if (failed) "曲目加载失败" else "正在加载全部曲目") { retry++ }
                } else {
                    if (tracks.isNotEmpty()) Surface(shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.secondaryContainer) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { selected = if (selected.size == tracks.size) emptySet() else tracks.map { it.id }.toSet() },
                                enabled = !busy) { Text(if (selected.size == tracks.size) "取消全选" else "全选") }
                            Label("${selected.size} 首", modifier = Modifier.weight(1f))
                            TextButton(onClick = { copying = true }, enabled = !busy && selected.isNotEmpty()) { Text("复制到") }
                            TextButton(onClick = { confirm = "remove" }, enabled = !busy && selected.isNotEmpty()) { Text("移除") }
                        }
                    }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        itemsIndexed(tracks, key = { _, song -> song.id.toString() }) { index, song ->
                            val checked = song.id in selected
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).toggleable(checked, enabled = !busy, role = Role.Checkbox) {
                                    selected = if (it) selected + song.id else selected - song.id
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked, null, Modifier.padding(8.dp))
                                    Column {
                                        Label(song.name, MaterialTheme.typography.titleSmall)
                                        Label(song.artist, MaterialTheme.typography.bodySmall, muted = true)
                                    }
                                }
                                fun move(to: Int) { tracks = tracks.toMutableList().apply { add(to, removeAt(index)) } }
                                TextButton({ move(index - 1) }, enabled = !busy && index > 0) { Text("上移") }
                                TextButton({ move(index + 1) }, enabled = !busy && index < tracks.lastIndex) { Text("下移") }
                            }
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed && (!songs || complete)) Text("未能确认全部更改，请重新查看歌单", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } },
        confirmButton = {
            Button(enabled = !busy && (if (songs) complete && tracks != original else name.isNotBlank()),
                onClick = {
                    if (songs) submit { editTracks(it, id, TrackEdit.Reorder, tracks.map { song -> song.id }) }
                    else submit { editInfo(it, id, name.trim(), description) }
                }) { Text(if (songs) "保存顺序" else "保存资料") }
        })
}

@Composable
internal fun CopyTracksDialog(s: PlayerState, ids: List<ULong>, exclude: ULong? = null, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val lists = s.editablePlaylists.filter { it.id != exclude && it.name.contains(query.trim(), true) }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("将 ${ids.size} 首歌加入歌单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("查找自建歌单") })
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text("未能确认全部歌曲已添加", color = MaterialTheme.colorScheme.error)
                if (lists.isEmpty()) Text("没有匹配的自建歌单")
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(lists) { _, list ->
                        TextButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    if (s.managePlaylist(list.id) { editTracks(it, list.id, TrackEdit.Add, ids) }) close()
                                    else failed = true
                                } finally { busy = false }
                            }
                        }) { Label(list.name, MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("取消") } })
}

package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.*

internal fun storageLabel(bytes: ULong): String {
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    val tenths = kotlin.math.round(value * 10).toLong()
    return "${tenths / 10}" + (if (tenths % 10L == 0L) "" else ".${tenths % 10}") + " ${units[unit]}"
}

@Composable
internal fun CloudTools(s: PlayerState, cloud: CloudContents, refresh: () -> Unit) {
    val api = s.repository as? TrackCollections ?: return
    val owner = s.account?.id ?: return
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val capacity = cloud.capacity
        val used = cloud.used
        Column(Modifier.weight(1f).padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (used != null) Text("已用 ${storageLabel(used)}" +
                (capacity?.let { " / ${storageLabel(it)}" } ?: ""), style = MaterialTheme.typography.labelLarge)
            if (used != null && capacity != null && capacity > 0uL) {
                LinearProgressIndicator(progress = { (used.toFloat() / capacity.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth())
            }
        }
        if (cloud.tracks.isNotEmpty()) TextButton(onClick = { open = true }) { Text("管理云盘") }
        TextButton(onClick = refresh) { Text("刷新") }
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var song by remember { mutableStateOf<TrackSummary?>(null) }
    var matching by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<TrackSummary?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf(emptyList<TrackSummary>()) }
    val selected = song
    val replacement = target
    val confirm = deleting || replacement != null
    LaunchedEffect(matching, query) {
        matches = emptyList()
        error = null
        if (matching && query.isNotBlank()) {
            delay(300)
            request({ s.repository.searchTracks(query.trim()) }, {
                matches = it
                if (it.isEmpty()) error = "没有找到匹配歌曲"
            }, { error = "搜索失败，请重试" })
        }
    }
    fun back() {
        if (busy) return
        error = null
        when {
            confirm -> { deleting = false; target = null }
            matching -> matching = false
            selected != null -> { song = null; query = "" }
            else -> open = false
        }
    }
    AlertDialog(onDismissRequest = ::back, title = {
        Text(when {
            deleting -> "从网易云盘永久删除？"
            replacement != null -> "确认纠正匹配？"
            matching -> "选择曲库中的正确版本"
            else -> "管理云盘"
        })
    }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selected != null) Text("《${selected.name}》 · ${selected.artist}")
            when {
                deleting -> Text("所有设备的云盘都会移除这首歌，无法撤销。")
                replacement != null -> Text("匹配到《${replacement.name}》 · ${replacement.artist} · ${replacement.album}")
                selected != null && !matching -> {
                    TextButton(onClick = { matching = true; query = selected.name }) { Text("纠正匹配") }
                    TextButton(onClick = { deleting = true }) { Text("从云盘删除", color = MaterialTheme.colorScheme.error) }
                }
                else -> {
                    OutlinedTextField(query, { query = it; matches = emptyList() }, singleLine = true,
                        label = { Text(if (matching) "搜索网易云曲库" else "查找云盘歌曲") })
                    val rows = remember(cloud, matching, query, matches) {
                        if (matching) matches else cloud.tracks.filter { it.matchesQuery(query.trim()) }
                    }
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(rows) { item ->
                            TextButton(onClick = { if (matching) target = item else song = item },
                                modifier = Modifier.fillMaxWidth()) {
                                Text("${item.name} · ${item.artist} · ${item.album}", Modifier.fillMaxWidth(), maxLines = 2)
                            }
                        }
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, dismissButton = { TextButton(onClick = ::back, enabled = !busy) { Text(if (selected == null) "关闭" else "返回") } },
        confirmButton = {
            if (confirm && selected != null) Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    request({
                        if (replacement == null) api.deleteCloudSong(owner, selected.id)
                        else api.matchCloudSong(owner, selected.id, replacement.id)
                    }, {
                        open = false
                        s.notice = PlayerNotice("已提交，正在刷新云盘")
                        refresh()
                    }, { busy = false; error = "未能确认结果，请刷新云盘后检查" })
                }
            }) { Text(if (deleting) "永久删除" else "确认匹配") }
        })
}

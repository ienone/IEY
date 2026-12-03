package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.iey.data.CommentEditor
import studio.iey.data.SongComment
import studio.iey.navigation.PlayerState
import studio.iey.navigation.request

internal class CommentActions(val owner: ULong, val edit: (String, SongComment?) -> Unit)
internal val LocalCommentActions = staticCompositionLocalOf<CommentActions?> { null }

@Composable
internal fun EditableComments(s: PlayerState, song: ULong, content: @Composable () -> Unit) {
    val api = s.repository as? CommentEditor
    val owner = s.account?.id
    if (api == null || owner == null) { content(); return }
    key(owner, song) {
        var revision by remember { mutableIntStateOf(0) }
        var pending by remember { mutableStateOf<Pair<String, SongComment?>?>(null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun submit(action: String, target: SongComment?, text: String) {
            if (busy) return
            busy = true
            error = false
            scope.launch {
                try {
                    request({ api.changeComment(owner, song, target?.id, action, text) }, {
                        pending = null
                        revision++
                    }, { error = true })
                } finally { busy = false }
            }
        }
        val actions = CommentActions(owner) { action, comment ->
            if (!busy) {
                pending = action to comment
                error = false
                if (action == "like" || action == "unlike") submit(action, comment, "")
            }
        }
        CompositionLocalProvider(LocalCommentActions provides actions) { key(revision) { content() } }
        pending?.let { (action, target) ->
            if (action != "post" && action != "delete" && !error) return@let
            var text by remember(action, target?.id) { mutableStateOf("") }
            val title = when (action) {
                "delete" -> "删除这条评论？"
                "post" -> target?.let { "回复 ${it.author}" } ?: "写评论"
                else -> "更新点赞失败"
            }
            AlertDialog(onDismissRequest = { if (!busy) pending = null }, title = { Text(title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        target?.let { Label(it.content, muted = true, maxLines = 3) }
                        if (action == "post") OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(),
                            enabled = !busy, minLines = 3, maxLines = 6, placeholder = { Text("分享你的感受") })
                        if (error) Text("未能确认操作结果，请检查评论", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { pending = null }, enabled = !busy) { Text("取消") } },
                confirmButton = { Button(onClick = { submit(action, target, text) },
                    enabled = !busy && (action != "post" || text.isNotBlank())) {
                    Text(when (action) { "delete" -> "删除"; "post" -> "发布"; else -> "重试" })
                } })
        }
    }
}

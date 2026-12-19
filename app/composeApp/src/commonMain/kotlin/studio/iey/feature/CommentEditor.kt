package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import studio.iey.data.CommentEditor
import studio.iey.data.SongComment
import studio.iey.navigation.PlayerState
import studio.iey.navigation.editingPlaybackText
import studio.iey.navigation.request

internal val LocalCommentActions = staticCompositionLocalOf<CommentActions?> { null }

internal class CommentDrafts(val song: ULong) {
    var thread by mutableStateOf<SongComment?>(null)
    var editor by mutableStateOf<CommentActions.Editor?>(null)
    val saved = mutableMapOf<ULong?, String>()
}

internal class CommentActions(
    val owner: ULong,
    private val state: CommentDrafts,
    private val api: CommentEditor,
    private val scope: CoroutineScope,
) {
    private val drafts = state.saved
    class Editor(val target: SongComment?, initial: String) {
        var field by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        val text get() = field.text
        fun insert(token: String) {
            val range = field.selection
            field = TextFieldValue(text.replaceRange(range.min, range.max, token), TextRange(range.min + token.length))
            failed = false
        }
        var failed by mutableStateOf(false)
        var focusOnOpen = true
    }

    var editor by state::editor
        private set
    var revision by mutableIntStateOf(0)
        private set
    var busy by mutableStateOf(false)
        private set
    var deleting by mutableStateOf<SongComment?>(null)
    var likeRetry by mutableStateOf<SongComment?>(null)
    var deleteFailed by mutableStateOf(false)
        private set

    fun collapse() {
        editor?.let {
            if (it.text.isBlank()) drafts.remove(it.target?.id) else drafts[it.target?.id] = it.text
        }
        editor = null
    }

    fun compose(target: SongComment?) {
        if (busy) return
        val same = editor != null && editor?.target?.id == target?.id
        collapse()
        if (!same) editor = Editor(target, drafts.remove(target?.id).orEmpty())
    }

    fun send() {
        val draft = editor ?: return
        if (draft.text.isBlank() || busy) return
        draft.failed = false
        submit("post", draft.target, draft.text, {
            drafts.remove(draft.target?.id)
            editor = null
        }, { draft.failed = true })
    }

    fun like(comment: SongComment) {
        likeRetry = null
        submit(if (comment.liked) "unlike" else "like", comment, "", {}, { likeRetry = comment })
    }

    fun confirmDelete(comment: SongComment) {
        deleteFailed = false
        deleting = comment
    }

    fun delete(comment: SongComment) {
        submit("delete", comment, "", {
            deleting = null
            drafts.remove(comment.id)
            if (editor?.target?.id == comment.id) editor = null
        }, { deleteFailed = true })
    }

    private fun submit(action: String, target: SongComment?, text: String, success: () -> Unit, failure: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                request({ api.changeComment(owner, state.song, target?.id, action, text) }, {
                    success()
                    revision++
                }, failure)
            } finally { busy = false }
        }
    }
}

@Composable
internal fun EditableComments(s: PlayerState, drafts: CommentDrafts, content: @Composable () -> Unit) {
    val api = s.repository as? CommentEditor
    val owner = s.account?.id
    val actions = if (api != null && owner != null) {
        val scope = rememberCoroutineScope()
        remember(api, owner, drafts) { CommentActions(owner, drafts, api, scope) }
    } else null
    CompositionLocalProvider(LocalCommentActions provides actions, content = content)
    if (actions != null) CommentConfirmation(actions)
}

@Composable
private fun CommentConfirmation(actions: CommentActions) {
    val deletion = actions.deleting
    val target = deletion ?: actions.likeRetry ?: return
    val dismiss = { actions.deleting = null; actions.likeRetry = null }
    AlertDialog(onDismissRequest = { if (!actions.busy) dismiss() },
        title = { Text(if (deletion != null) "删除这条评论？" else "更新点赞失败") },
        text = {
            Column {
                Label(target.content, muted = true, maxLines = 3)
                if (deletion != null && actions.deleteFailed) Text("未能确认操作结果，请检查评论", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !actions.busy) { Text("取消") } },
        confirmButton = {
            Button(onClick = { if (deletion != null) actions.delete(target) else actions.like(target) }, enabled = !actions.busy) {
                Text(if (deletion != null) "删除" else "重试")
            }
        })
}

@Composable
internal fun InlineCommentEditor(target: SongComment?) {
    val actions = LocalCommentActions.current ?: return
    val draft = actions.editor?.takeIf { it.target?.id == target?.id } ?: return
    val focus = remember(draft) { FocusRequester() }
    val reveal = remember { BringIntoViewRequester() }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).bringIntoViewRequester(reveal),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(draft.field, { draft.field = it; draft.failed = false },
            Modifier.fillMaxWidth().focusRequester(focus).editingPlaybackText().testTag("comment-editor"),
            readOnly = actions.busy, minLines = 2, maxLines = 5, shape = RoundedCornerShape(16.dp),
            label = target?.let { { Text("回复 ${it.author}", maxLines = 1) } },
            placeholder = if (target == null) ({ Text("分享你的感受") }) else null)
        if (draft.failed) Text("未能确认发送结果，请检查评论", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CommentEmoticonButton(!actions.busy) {
                draft.insert(it)
                focus.requestFocus()
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = actions::collapse, enabled = !actions.busy) { Text("收起") }
            Button(onClick = actions::send, enabled = !actions.busy && draft.text.isNotBlank()) {
                Text(if (target == null) "发布" else "发送")
            }
        }
    }
    LaunchedEffect(draft) {
        if (draft.focusOnOpen) {
            draft.focusOnOpen = false
            focus.requestFocus()
            withFrameNanos { }
            reveal.bringIntoView()
        }
    }
}

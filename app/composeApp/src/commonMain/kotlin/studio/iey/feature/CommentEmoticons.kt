package studio.iey.feature

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

// Keep NetEase names on the wire. Its web images are only 21 px wide.
internal val emoticons = mapOf(
    "大笑" to "😄", "可爱" to "😊", "憨笑" to "😁", "色" to "😍", "亲亲" to "😘",
    "惊恐" to "😱", "流泪" to "😢", "亲" to "😚", "呆" to "😶", "哀伤" to "😔",
    "呲牙" to "😬", "吐舌" to "😛", "撇嘴" to "😒", "怒" to "😠", "奸笑" to "😏",
    "汗" to "😓", "痛苦" to "😣", "惶恐" to "😨", "生病" to "🤒", "口罩" to "😷",
    "大哭" to "😭", "晕" to "😵", "发怒" to "🤬", "开心" to "😃", "鬼脸" to "😜",
    "皱眉" to "😖", "流感" to "🤧", "爱心" to "❤️", "心碎" to "💔", "钟情" to "💘",
    "星星" to "⭐", "生气" to "😤", "便便" to "💩", "强" to "👍", "弱" to "👎",
    "拜" to "🙏", "牵手" to "🤝", "跳舞" to "💃", "禁止" to "🚫", "这边" to "👉",
    "爱意" to "💞", "示爱" to "🌹", "嘴唇" to "💋", "狗" to "🐶", "猫" to "🐱",
    "猪" to "🐷", "兔子" to "🐰", "小鸡" to "🐥", "公鸡" to "🐓", "幽灵" to "👻",
    "圣诞" to "🎄", "外星" to "👽", "钻石" to "💎", "礼物" to "🎁", "男孩" to "👦",
    "女孩" to "👧", "蛋糕" to "🎂", "18" to "🔞", "圈" to "⭕", "叉" to "❌",
)
private val token = Regex("""\[([^\[\]\r\n]{1,16})]""")

@Composable
internal fun CommentBody(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = Color.Unspecified, maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null) {
    val display = remember(text) {
        if ('[' !in text) text else token.replace(text) { emoticons[it.groupValues[1]] ?: it.value }
    }
    Text(display, modifier, color = color, style = style, maxLines = maxLines, overflow = overflow, onTextLayout = onTextLayout)
}

@Composable
internal fun CommentEmoticonButton(enabled: Boolean, insert: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        QuietIconButton({ open = true }, enabled = enabled) {
            Icon(Glyph.Mood.vector(false), "表情", Modifier.size(22.dp))
        }
        IeyMenu(open, { open = false }, Modifier.width(264.dp).heightIn(max = 248.dp)) {
            for (row in emoticons.entries.chunked(6)) Row {
                for ((name, symbol) in row) ControlHint(name) {
                    QuietIconButton({
                        open = false
                        insert("[$name]")
                    }, Modifier.size(44.dp).testTag("insert-emoticon-$name").semantics { contentDescription = name }) {
                        Text(symbol, fontSize = 24.sp, lineHeight = 30.sp)
                    }
                }
            }
        }
    }
}

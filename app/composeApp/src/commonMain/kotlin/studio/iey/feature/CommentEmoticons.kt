package studio.iey.feature

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage

// NetEase's web comment renderer maps these bracketed names to its public emt image IDs.
private val emoticons = mapOf(
    "大笑" to 86, "可爱" to 85, "憨笑" to 359, "色" to 95, "亲亲" to 363,
    "惊恐" to 96, "流泪" to 356, "亲" to 362, "呆" to 352, "哀伤" to 342,
    "呲牙" to 343, "吐舌" to 348, "撇嘴" to 353, "怒" to 361, "奸笑" to 341,
    "汗" to 97, "痛苦" to 346, "惶恐" to 354, "生病" to 350, "口罩" to 351,
    "大哭" to 357, "晕" to 355, "发怒" to 115, "开心" to 360, "鬼脸" to 94,
    "皱眉" to 87, "流感" to 358, "爱心" to 33, "心碎" to 34, "钟情" to 303,
    "星星" to 309, "生气" to 314, "便便" to 89, "强" to 13, "弱" to 372,
    "拜" to 14, "牵手" to 379, "跳舞" to 380, "禁止" to 374, "这边" to 262,
    "爱意" to 106, "示爱" to 376, "嘴唇" to 367, "狗" to 81, "猫" to 78,
    "猪" to 100, "兔子" to 459, "小鸡" to 450, "公鸡" to 461, "幽灵" to 116,
    "圣诞" to 411, "外星" to 101, "钻石" to 52, "礼物" to 107, "男孩" to 0,
    "女孩" to 1, "蛋糕" to 337, "18" to 186, "圈" to 312, "叉" to 313,
)
private val token = Regex("""\[([^\[\]\r\n]{1,16})]""")

@Composable
internal fun CommentBody(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = Color.Unspecified, maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null) {
    val remote = LocalRemoteArtwork.current
    val tokens = remember(text, remote) {
        if (remote && '[' in text) token.findAll(text).mapNotNull { match ->
            emoticons[match.groupValues[1]]?.let { match.range to it }
        }.toList() else emptyList()
    }
    if (tokens.isEmpty()) {
        Text(text, modifier, color = color, style = style, maxLines = maxLines, overflow = overflow, onTextLayout = onTextLayout)
        return
    }
    val failed = remember(text) { mutableStateMapOf<Int, Boolean>() }
    val body = buildAnnotatedString {
        var last = 0
        for ((range, id) in tokens) {
            append(text.substring(last, range.first))
            val original = text.substring(range)
            if (failed[id] == true) append(original) else appendInlineContent(id.toString(), original)
            last = range.last + 1
        }
        append(text.substring(last))
    }
    val images = remember(tokens, failed) {
        tokens.map { it.second }.distinct().associate { id ->
            id.toString() to InlineTextContent(Placeholder(1.25.em, 1.25.em, PlaceholderVerticalAlign.TextCenter)) {
                AsyncImage("https://s1.music.126.net/style/web2/emt/emoji_$id.png", null, Modifier.fillMaxSize().testTag("comment-emoticon-$id"),
                    onError = { failed[id] = true })
            }
        }
    }
    Text(body, modifier, color = color, style = style, maxLines = maxLines, overflow = overflow,
        inlineContent = images, onTextLayout = onTextLayout ?: {})
}

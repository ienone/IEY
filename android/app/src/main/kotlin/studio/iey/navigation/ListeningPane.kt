package studio.iey.navigation

import studio.iey.feature.Glyph

internal enum class ListeningPane(val label: String, val icon: Glyph) {
    Details("详情", Glyph.Info),
    Queue("队列", Glyph.Queue),
    Lyrics("歌词", Glyph.Lyrics),
    Comments("评论", Glyph.Comment),
    Room("一起听", Glyph.Together),
    Inbox("消息", Glyph.Reply),
}

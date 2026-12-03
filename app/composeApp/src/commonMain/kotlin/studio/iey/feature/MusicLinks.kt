package studio.iey.feature

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import studio.iey.navigation.PlayerNotice
import studio.iey.navigation.PlayerState

internal enum class MusicLinkKind(val label: String, private val path: String) {
    Song("歌曲", "song"), Album("专辑", "album"), Artist("歌手", "artist"), Playlist("歌单", "playlist");

    fun url(id: ULong) = "https://music.163.com/$path?id=$id"
}

internal class MusicLinkAction(val copy: Boolean, private val send: (url: String, title: String) -> Unit) {
    val icon get() = if (copy) Glyph.Copy else Glyph.Share
    fun label(kind: MusicLinkKind) = if (copy) "复制${kind.label}链接" else "分享${kind.label}"

    fun excerpt(s: PlayerState, text: String, title: String) {
        try {
            send(text, title)
            if (copy) s.notice = PlayerNotice("已复制歌词")
        } catch (_: RuntimeException) { s.notice = PlayerNotice("无法分享歌词") }
    }

    fun invite(s: PlayerState, url: String) {
        try {
            send(url, "来网易云和我一起听")
            if (copy) s.notice = PlayerNotice("已复制一起听邀请链接")
        } catch (_: RuntimeException) { s.notice = PlayerNotice("无法分享邀请链接") }
    }

    fun perform(s: PlayerState, kind: MusicLinkKind, id: ULong, title: String) {
        try {
            send(kind.url(id), title)
            if (copy) s.notice = PlayerNotice("已复制${kind.label}链接")
        } catch (_: RuntimeException) {
            s.notice = PlayerNotice(if (copy) "暂时无法写入剪贴板" else "无法打开系统分享")
        }
    }
}

internal val LocalMusicLinks = staticCompositionLocalOf<MusicLinkAction?> { null }

@Composable
internal fun MusicLinkButton(s: PlayerState, kind: MusicLinkKind, id: ULong, title: String, color: Color? = null) {
    val action = LocalMusicLinks.current ?: return
    val label = action.label(kind)
    Action(action.icon, label, { action.perform(s, kind, id, title) }, ActionTone.Ghost,
        size = 48.dp, iconSize = 22.dp, contentColor = color)
}

internal data class SharedMusic(val kind: MusicLinkKind, val id: ULong) {
    val route get() = when (kind) {
        MusicLinkKind.Song -> "shared-song/$id"
        MusicLinkKind.Playlist -> "list/$id"
        MusicLinkKind.Album -> "album/$id"
        MusicLinkKind.Artist -> "artist/$id"
    }
}

private val musicUrl = Regex(
    """https?://(?:y\.)?music\.163\.com/(?:#/)?(?:m/)?(song|playlist|album|artist)(?:/([0-9]+)|/?\?([^\s#]+))""",
    RegexOption.IGNORE_CASE,
)
private val idParameter = Regex("""(?:^|&)id=([0-9]+)(?=&|$|[^a-zA-Z0-9_.%-])""")

internal fun sharedMusic(text: String): SharedMusic? {
    val match = musicUrl.find(text) ?: return null
    val kind = MusicLinkKind.entries.first { it.name.equals(match.groupValues[1], ignoreCase = true) }
    val raw = match.groups[2]?.value ?: idParameter.find(match.groupValues[3])?.groupValues?.get(1)
    return raw?.toULongOrNull()?.takeIf { it > 0uL }?.let { SharedMusic(kind, it) }
}

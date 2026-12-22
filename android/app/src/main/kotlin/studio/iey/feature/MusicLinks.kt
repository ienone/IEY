package studio.iey.feature

import studio.iey.bindings.MusicLinkKind
import studio.iey.bindings.SharedMusic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import studio.iey.navigation.PlayerNotice
import studio.iey.navigation.PlayerState

internal val MusicLinkKind.label: String get() = when (this) {
    MusicLinkKind.SONG -> "歌曲"
    MusicLinkKind.ALBUM -> "专辑"
    MusicLinkKind.ARTIST -> "歌手"
    MusicLinkKind.PLAYLIST -> "歌单"
}

internal fun MusicLinkKind.url(id: ULong) = "https://music.163.com/${name.lowercase()}?id=$id"

internal class MusicLinkAction(private val send: (url: String, title: String) -> Unit) {
    val icon get() = Glyph.Share
    fun label(kind: MusicLinkKind) = "分享${kind.label}"

    fun excerpt(s: PlayerState, text: String, title: String) {
        try {
            send(text, title)
        } catch (_: RuntimeException) { s.notice = PlayerNotice("无法分享歌词") }
    }

    fun invite(s: PlayerState, url: String) {
        try {
            send(url, "来网易云和我一起听")
        } catch (_: RuntimeException) { s.notice = PlayerNotice("无法分享邀请链接") }
    }

    fun perform(s: PlayerState, kind: MusicLinkKind, id: ULong, title: String) {
        try {
            send(kind.url(id), title)
        } catch (_: RuntimeException) {
            s.notice = PlayerNotice("无法打开系统分享")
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

internal val SharedMusic.route get() = when (kind) {
    MusicLinkKind.SONG -> "shared-song/$id"
    MusicLinkKind.PLAYLIST -> "list/$id"
    MusicLinkKind.ALBUM -> "album/$id"
    MusicLinkKind.ARTIST -> "artist/$id"
}

internal fun sharedMusic(text: String): SharedMusic? =
    if ("://" in text) studio.iey.bindings.sharedMusic(text) else null

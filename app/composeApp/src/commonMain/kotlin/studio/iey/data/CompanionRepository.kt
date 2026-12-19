package studio.iey.data

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal class RoomRejected(hint: String) : Exception(hint)

interface PublicProfiles {
    suspend fun publicProfile(id: ULong): JsonObject
    suspend fun profilePlaylists(id: ULong): List<PlaylistSummary>
}

internal fun String.secureArtwork() = if (startsWith("http://")) "https://" + removePrefix("http://") else this
internal fun JsonObject.artwork() = text("coverImgUrl", "picUrl", "coverUrl", "imgUrl", "avatarUrl")?.secureArtwork()

internal fun JsonObject.contextPlaylists() = rows("playlists").mapNotNull {
    PlaylistSummary(it.id("id") ?: return@mapNotNull null, it.text("name") ?: return@mapNotNull null,
        it.text("trackCount")?.toLongOrNull() ?: 0, it.artwork())
}

interface CompanionRepository {
    suspend fun roomRequest(owner: ULong, action: String, parameters: JsonObject): JsonObject
    suspend fun messages(owner: ULong, section: String, peer: ULong = 0u, cursor: Long = -1, message: String = ""): JsonObject
    suspend fun songContext(id: ULong, section: String): JsonObject
}

internal suspend fun <T> optional(load: suspend () -> T): T? = try {
    load()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    null
}

internal fun JsonObject.obj(name: String): JsonObject {
    val value = get(name)
    if (value is JsonObject) return value
    val encoded = (value as? JsonPrimitive)?.contentOrNull
    if (encoded?.startsWith("{") == true)
        runCatching { Json.parseToJsonElement(encoded) as? JsonObject }.getOrNull()?.let { return it }
    return JsonObject(emptyMap())
}
internal fun JsonObject.text(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { (get(it) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
internal fun JsonObject.id(vararg keys: String) = text(*keys)?.toULongOrNull()?.takeIf { it > 0uL }
internal fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal data class Correspondent(val id: ULong, val name: String, val avatar: String? = null)
internal fun JsonObject.contact(): Correspondent? {
    val id = id("userId", "uid", "sendUid", "id") ?: return null
    return Correspondent(id, text("nickname", "nickName", "name") ?: id.toString(), text("avatarUrl", "avatar")?.secureArtwork())
}

internal data class SharedResource(val title: String, val caption: String?, val image: String?)

internal data class Letter(
    val sender: Correspondent?,
    val text: String,
    val time: Long,
    val unread: Int = 0,
    val link: String? = null,
    val messageId: String? = null,
    val coverUrl: String? = null,
    val songId: ULong? = null,
    val songTitle: String? = null,
    val songArtist: String? = null,
    val shared: SharedResource? = null,
) {
    val roomActivity get() = songId != null || sender == null
    val roomKey get() = "${sender?.id}:$time:${messageId ?: text}"
}

internal enum class InboxSection(val label: String, val method: String, val field: String) {
    Private("私信", "private", "msgs"),
    Comments("评论", "comments", "comments"),
    Mentions("@我", "mentions", "forwards"),
    Notices("通知", "notices", "notices"),
}

internal fun JsonObject.unreadCounts(): Map<InboxSection, Int> {
    val source = obj("data").ifEmpty { this }
    return buildMap {
        fun count(section: InboxSection, vararg fields: String) {
            source.text(*fields)?.toIntOrNull()?.let { put(section, it.coerceAtLeast(0)) }
        }
        count(InboxSection.Private, "privatemsg", "privateMsg", "msg", "newMsgCount")
        count(InboxSection.Comments, "comment", "comments")
        count(InboxSection.Mentions, "forward", "forwards", "at")
        count(InboxSection.Notices, "notice", "notices")
    }
}

internal fun JsonObject.letter(owner: ULong, contacts: Boolean): Letter {
    val payload = sequenceOf("lastMsg", "msg", "notice", "json").map { obj(it) }
        .firstOrNull { it.isNotEmpty() } ?: this
    val sender = obj("fromUser").contact() ?: obj("user").contact() ?: payload.obj("user").contact()
    val who = if (contacts && sender?.id == owner) obj("toUser").contact() ?: sender else sender
    val music = listOf("song", "playlist", "album", "artist").firstNotNullOfOrNull { type ->
        val resource = payload.obj(type)
        val id = resource.id("id") ?: return@firstNotNullOfOrNull null
        val artists = resource.rows("artists").ifEmpty { resource.rows("ar") }.mapNotNull { it.text("name") }
        val by = artists.joinToString(" / ").ifEmpty { resource.obj("artist").text("name")
            ?: resource.obj("creator").text("nickname") ?: resource.text("artistName").orEmpty() }
        val image = resource.artwork() ?: resource.obj("album").artwork() ?: resource.obj("al").artwork()
        "https://music.163.com/$type?id=$id" to SharedResource(resource.text("name", "title").orEmpty(),
            by.takeIf { it.isNotBlank() }, image)
    }
    val content = payload.text("msg", "content", "text", "message", "title", "description")
        ?: payload.obj("comment").text("content") ?: text("content", "title", "msg")?.takeUnless { it.startsWith("{") }
    val body = content ?: music?.second?.title?.takeIf(String::isNotBlank) ?: "收到一条消息"
    return Letter(who, body, text("time", "lastMsgTime", "sendTime", "createTime")?.toLongOrNull() ?: 0,
        text("newMsgCount", "unreadCount")?.toIntOrNull() ?: 0,
        music?.first ?: payload.text("url", "nativeUrl", "shareUrl") ?: body.takeIf { "music.163.com" in it },
        messageId = text("id", "msgId"), shared = music?.second)
}

internal data class RoomTrack(val song: ULong, val businessId: String, val name: String, val artist: String,
    val cover: String?, val by: String?, val sender: ULong?, val self: Boolean,
    val likeCount: Long?, val liked: Boolean, val upCount: Long?, val upvoted: Boolean) {
    // Votes are additive for one room entry. A heartbeat or queue fetch started
    // before a vote can arrive after its acknowledgement.
    fun mergeVotes(other: RoomTrack?): RoomTrack {
        if (other == null || businessId != other.businessId || song != other.song) return this
        return copy(likeCount = likeCount.maxKnown(other.likeCount), liked = liked || other.liked,
            upCount = upCount.maxKnown(other.upCount), upvoted = upvoted || other.upvoted)
    }
}

private fun Long?.maxKnown(other: Long?) = when {
    this == null -> other
    other == null -> this
    else -> maxOf(this, other)
}
private fun JsonObject.votes(key: String) = text(key)?.toLongOrNull()?.takeIf { it >= 0 }

// Both the current song and the played-song detail can supply the room total.
internal fun RoomTrack.withVoteInfo(data: JsonObject): RoomTrack {
    val info = data.obj("songInfo")
    if (info.text("bizId", "songBizId")?.let { it != businessId } == true) return this
    return copy(likeCount = likeCount.maxKnown(info.votes("zanCnt")).maxKnown(data.votes("playingSongZanCnt")),
        liked = liked || data.text("liked") == "true" || info.text("liked") == "true")
}

internal fun JsonObject.playingTrack(previous: RoomTrack? = null): RoomTrack? {
    val track = if ("playSong" in this) obj("playSong").roomTrack() else previous
    return track?.mergeVotes(previous)?.withVoteInfo(this)
}

internal fun JsonObject.roomTrack(): RoomTrack? {
    val track = obj("songInfo").ifEmpty { this }
    val id = track.id("resourceId", "songId") ?: return null
    val entry = track.text("bizId", "songBizId") ?: return null
    val artist = track.roomArtist()
    return RoomTrack(id, entry, track.text("title", "name") ?: "歌曲 $id", artist.orEmpty(),
        track.artwork(), text("nickname", "rcmdNickname"), id("rcmdUid", "songRcmdUid"),
        text("selfRcmd") == "true", track.votes("zanCnt"), (track.text("liked") ?: text("liked")) == "true",
        track.votes("upCnt"), (track.text("uped") ?: text("uped")) == "true")
}

internal data class MultiRoom(
    val id: String,
    val chat: String?,
    val users: List<Correspondent>,
    val count: Int,
    val current: RoomTrack?,
    val playedMs: Long,
    val version: String?,
    val reportedCount: Boolean,
)
internal fun JsonObject.multiRoom(): MultiRoom? {
    val snapshot = obj("multiLtRoomSnapshot").ifEmpty { this }
    val id = snapshot.text("roomId") ?: return null
    val info = snapshot.obj("multiRoomInfoDTO").ifEmpty { snapshot.obj("roomInfo") }
    val group = snapshot.obj("multiLtRoomUserAgg").ifEmpty { snapshot.obj("roomUserList") }
    val users = group.rows("onlineUserInfos").ifEmpty { info.rows("roomUsers") }.mapNotNull { it.contact() }.distinctBy { it.id }
    val play = snapshot.obj("roomPlaySongInfo")
    val online = group.text("onlineNums")?.toIntOrNull()?.takeIf { it > 0 }
    return MultiRoom(id, info.text("chatRoomId"), users, online ?: users.size,
        play.playingTrack(), play.text("playedTime")?.toLongOrNull() ?: 0, play.text("version"), online != null)
}

private fun JsonObject.roomArtist(): String? =
    (this["artistName"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.joinToString(" / ")?.takeIf { it.isNotBlank() } ?: text("artistName", "artist", "singer")

internal fun JsonObject.roomLetter(room: String, owner: ULong): Letter? {
    if (text("roomId")?.let { it != room } == true) return null
    val allowed = this["onlyCanSeeUserIds"] as? JsonArray
    if (!allowed.isNullOrEmpty() && allowed.none { (it as? JsonPrimitive)?.content == owner.toString() }) return null
    val body = obj("imChatRoomMsgBody")
    val song = obj("resourceInfo").ifEmpty { body.obj("resourceInfo") }
    val link = song.id("resourceId", "songId")?.let { "https://music.163.com/song?id=$it" }
    val rich = body.obj("msgRichText").rows("contentTextList").mapNotNull { it.text("text") }.joinToString("")
    val value = body.text("text", "msg", "mainStateText") ?: text("text", "msg")
        ?: rich.takeIf { it.isNotBlank() } ?: song.text("title") ?: obj("emoji").text("emojiName") ?: return null
    // A top-level id may identify the event itself. It is not a listener id.
    val sender = obj("userInfo").contact() ?: obj("fromUser").contact()
        ?: id("sendUid", "userId", "uid")?.let {
            Correspondent(it, text("nickname", "nickName", "name") ?: "听友", text("avatarUrl", "avatar")?.secureArtwork())
        }
    return Letter(sender, value, text("sendTime", "time")?.toLongOrNull() ?: return null, link = link,
        messageId = text("msgId", "id"), coverUrl = song.artwork(), songId = song.id("resourceId", "songId"),
        songTitle = song.text("title", "songName", "name"), songArtist = song.roomArtist())
}

package studio.iey.data

import kotlinx.coroutines.CancellationException
import studio.iey.bindings.Multi
import studio.iey.bindings.MultiReply
import studio.iey.bindings.RoomBeat
import studio.iey.bindings.RoomLine
import studio.iey.bindings.RoomSong
import studio.iey.bindings.RoomStatus
import studio.iey.bindings.RoomVotes

internal class RoomRejected(hint: String, val code: Long? = null) : Exception(hint)

data class PublicProfile(val contact: Correspondent, val details: ListenerDetails)
data class InboxPage(
    val messages: List<Letter> = emptyList(),
    val more: Boolean = false,
    val counts: Map<InboxSection, Int> = emptyMap(),
)

internal fun String.secureArtwork() = if (startsWith("http://")) "https://" + removePrefix("http://") else this
data class SongInfo(
    val publishedMs: Long? = null,
    val aliases: List<String> = emptyList(),
    val credits: Map<String, List<String>> = emptyMap(),
    val playlists: List<PlaylistSummary> = emptyList(),
)

interface CompanionRepository {
    suspend fun roomRequest(owner: ULong, action: Multi): MultiReply
    suspend fun messages(owner: ULong, section: String, peer: ULong = 0u, cursor: Long = -1, message: String = ""): InboxPage
    suspend fun songContext(id: ULong, section: String): SongInfo
}

// Keep private URLs, paths and message contents out of logs.
internal fun Exception.reportFailure(operation: String) {
    java.util.logging.Logger.getLogger("studio.iey").warning("$operation (${javaClass.simpleName})")
}

internal suspend fun <T> optional(load: suspend () -> T): T? = try {
    load()
} catch (cancel: CancellationException) {
    throw cancel
} catch (error: Exception) {
    error.reportFailure("可选数据加载失败")
    null
}

data class Correspondent(val id: ULong, val name: String, val avatar: String? = null)
data class SharedResource(val title: String, val caption: String?, val image: String?)

data class Letter(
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

enum class InboxSection(val label: String, val method: String) {
    Private("私信", "private"),
    Comments("评论", "comments"),
    Mentions("@我", "mentions"),
    Notices("通知", "notices"),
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
internal fun RoomSong.toRoomTrack() = RoomTrack(id, entry, title ?: "歌曲 $id", artist,
    cover, by, author, mine, likes?.toLong(), liked, up?.toLong(), voted)

internal fun RoomTrack.withVoteInfo(data: RoomVotes): RoomTrack =
    if (data.entry != businessId) this
    else copy(likeCount = likeCount.maxKnown(data.likes?.toLong()), liked = liked || data.liked)

internal fun RoomBeat.playingTrack(previous: RoomTrack? = null): RoomTrack? {
    val current = if (specified) track?.toRoomTrack() else previous
    return current?.mergeVotes(previous)?.withVoteInfo(RoomVotes(current.businessId, likes, liked))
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

internal fun RoomStatus.multiRoom(): MultiRoom? {
    val id = room ?: return null
    val users = members.map { it.toContact() }
    return MultiRoom(id, chat, users, count?.toInt() ?: users.size,
        play.playingTrack(), play.position?.toLong() ?: 0, play.version, count != null)
}

internal fun RoomLine.toLetter() = Letter(sender?.toContact(), text, time.toLong(),
    link = song?.let { "https://music.163.com/song?id=$it" }, messageId = key,
    coverUrl = cover, songId = song, songTitle = title, songArtist = artist)

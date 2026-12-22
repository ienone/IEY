package studio.iey.data

import kotlinx.serialization.Serializable
import studio.iey.bindings.Multi
import studio.iey.bindings.MultiReply

@Serializable
data class ArtistRef(val id: ULong, val name: String)

@Serializable
data class TrackSummary(
    val id: ULong,
    val name: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long,
    val coverUrl: String? = null,
    val artistRefs: List<ArtistRef> = emptyList(),
    val albumId: ULong? = null,
)

data class PlaylistSummary(
    val id: ULong,
    val name: String,
    val trackCount: Long,
    val coverUrl: String? = null,
    val isLikedPlaylist: Boolean = false,
    val creatorName: String? = null,
    val libraryKind: PlaylistKind? = null,
)

enum class PlaylistKind { Created, Saved }

data class PlaylistAddition(val alreadyPresent: Boolean, val trackCount: Long)

enum class TrackEdit(val wire: String) { Add("add"), Remove("del"), Reorder("order") }

data class PlaylistDetail(
    val summary: PlaylistSummary,
    val coverUrl: String?,
    val totalTracks: Int,
    val offset: Int,
    val tracks: List<TrackSummary>,
    val creatorName: String? = null,
    val description: String? = null,
    val trackIds: List<ULong>? = null,
)

// Continue in the order returned by the first page. Re-reading the playlist for
// each offset can skip or duplicate songs if the upstream order changes mid-scroll.
internal suspend fun IeyRepository.playlistPage(
    id: ULong, snapshot: PlaylistDetail?, offset: Int, limit: Int, loaded: List<TrackSummary> = emptyList(),
): PlaylistDetail {
    val ids = snapshot?.trackIds
    if (ids == null || snapshot.summary.id != id || ids.size != snapshot.totalTracks) {
        return playlistDetail(id, offset, limit)
    }
    val start = offset.coerceIn(0, ids.size)
    val end = start + limit.coerceIn(0, ids.size - start)
    // A manual queue edit can shift the requested range. Keep catalog order authoritative.
    val tracks = when {
        start == end -> emptyList()
        end <= loaded.size && (start until end).all { loaded[it].id == ids[it] } -> loaded.subList(start, end).toList()
        else -> playlistSongs(ids.subList(start, end))
    }
    return snapshot.copy(offset = start, tracks = tracks)
}

data class WordTiming(val startMs: Long, val durationMs: Long, val text: String)

data class LyricLine(
    val startMs: Long,
    val durationMs: Long?,
    val text: String,
    val words: List<WordTiming>,
    val translation: String?,
    val romanization: String? = null,
)

data class LyricDocument(val lines: List<LyricLine>)

enum class Quality(val label: String) {
    Standard("标准"), Higher("较高"), Exhigh("极高"), Lossless("SQ 无损"),
    Hires("Hi-Res"), Jyeffect("高清环绕声"), Sky("沉浸环绕声"), Vivid("臻音"), Jymaster("超清母带"),
}

enum class PlaybackMode(val label: String) {
    ListLoop("列表循环"), InOrder("顺序播放"), RepeatTrack("单曲循环"), Shuffle("随机播放");

    companion object {
        fun restore(name: String?) = entries.find { it.name == name } ?: ListLoop
    }
}

enum class Availability {
    Playable,
    TrialOnly,
    Unavailable,
    Expired,
}

@Serializable
data class TrialRange(val startMs: Long, val endMs: Long)

@Serializable
data class StreamFormat(
    val codec: String? = null,
    val sampleRateHz: Int? = null,
    val bitrateBps: Int? = null,
    val sizeBytes: Long? = null,
)

@Serializable
data class StreamResolution(
    val songId: ULong,
    val url: String?,
    val actualQuality: Quality?,
    val expiresAtEpochMs: Long?,
    val trialRange: TrialRange?,
    val availability: Availability,
    val format: StreamFormat = StreamFormat(),
)

data class CatalogEntry(
    val id: ULong,
    val name: String,
    val coverUrl: String?,
    val artists: List<String> = emptyList(),
    val publishedMs: Long? = null,
    val trackCount: Int? = null,
)

enum class SavedMedia(val label: String, val route: String, val facet: Int) {
    Albums("专辑", "saved-albums", 3),
    Artists("歌手", "saved-artists", 2),
}

data class CatalogSlice<T>(val items: List<T>, val more: Boolean, val total: Int? = null)

data class DailySelection(val tracks: List<TrackSummary>, val reasons: Map<ULong, String> = emptyMap())

data class CatalogDetail(
    val entry: CatalogEntry,
    val tracks: List<TrackSummary>,
    val biography: String? = null,
    val portraitUrl: String? = null,
    val artistRefs: List<ArtistRef> = emptyList(),
)

data class ChartPreview(val playlist: PlaylistSummary, val tracks: List<TrackSummary>)

data class LikedSongs(val ids: Set<ULong>, val tracks: List<TrackSummary>)

@Serializable
data class RecentPlay(
    val track: TrackSummary,
    val playedAtMs: Long? = null,
    val firstLocalPlayMs: Long? = null,
    val localPlays: Int = 0,
    val heardSeconds: Long = 0,
)

data class ListeningRank(val track: TrackSummary, val plays: Long)

data class PlayStats(val secondsByDay: List<Long>, val ranking: List<ListeningRank> = emptyList()) {
    init {
        require(secondsByDay.size == 7 && secondsByDay.all { it >= 0 })
    }
}

data class Listener(val id: ULong, val nickname: String, val avatarUrl: String?)

data class ListenerDetails(
    val backgroundUrl: String?,
    val signature: String?,
    val follows: UInt?,
    val followers: UInt?,
    val level: UInt?,
    val listenSongs: UInt?,
)

data class PlaylistTag(val group: String, val name: String, val hot: Boolean, val featured: Boolean)
data class PlaylistBatch(val items: List<PlaylistSummary>, val more: Boolean, val before: ULong?)

enum class RadioMode(val label: String) {
    DEFAULT("默认"), FAMILIAR("熟悉"), EXPLORE("探索"), EXERCISE("运动"), FOCUS("专注"), NIGHT_EMO("深夜")
}

data class CloudContents(val tracks: List<TrackSummary>, val used: ULong?, val capacity: ULong?)

interface IeyRepository {
    suspend fun room(owner: ULong): ListeningRoom?
    suspend fun connectPair(owner: ULong, room: String?, inviter: ULong?): RoomConnection
    suspend fun leaveRoom(owner: ULong, room: String)
    suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>): RoomSnapshot
    suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong)
    suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long)
    suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong)
    suspend fun roomTracks(owner: ULong, ids: List<ULong>): List<TrackSummary>

    suspend fun roomRequest(owner: ULong, action: Multi): MultiReply
    suspend fun messages(owner: ULong, section: String, peer: ULong = 0u, cursor: Long = -1, message: String = ""): InboxPage
    suspend fun songContext(id: ULong, section: String): SongInfo

    val defaultQuality: Quality
        get() = Quality.Standard

    suspend fun editInfo(owner: ULong, id: ULong, name: String, description: String)
    suspend fun deleteList(owner: ULong, id: ULong)
    suspend fun editTracks(owner: ULong, id: ULong, edit: TrackEdit, songs: List<ULong>)

    suspend fun addPlaylistSong(owner: ULong, playlist: ULong, song: ULong): PlaylistAddition
    suspend fun createPlaylist(owner: ULong, name: String, privateList: Boolean, draftId: String): PlaylistSummary

    suspend fun playlistSongs(ids: List<ULong>): List<TrackSummary>

    // Guests have no personal edition and share the discovery feed.
    suspend fun todaySelection(): DailySelection?
    suspend fun recommendationDates(): List<kotlinx.datetime.LocalDate>
    suspend fun pastSelection(date: kotlinx.datetime.LocalDate): DailySelection

    suspend fun savedCatalog(kind: SavedMedia, offset: Int, limit: Int): CatalogSlice<CatalogEntry>
    suspend fun catalogSaved(kind: SavedMedia, id: ULong): Boolean
    suspend fun setCatalogSaved(owner: ULong, kind: SavedMedia, id: ULong, saved: Boolean)

    suspend fun allTimeRanking(): List<ListeningRank>

    suspend fun lyricSearch(query: String, offset: Int, limit: Int): List<TrackSummary>
    suspend fun radioMode(owner: ULong, mode: RadioMode): List<TrackSummary>
    suspend fun dislikeDaily(owner: ULong, song: ULong)

    suspend fun reportListen(owner: ULong, song: ULong, source: ULong?, seconds: UInt)
    suspend fun heartTracks(owner: ULong, playlist: ULong, song: ULong): List<TrackSummary>
    suspend fun cloudLyrics(owner: ULong, song: ULong): LyricDocument

    suspend fun trackDetail(song: ULong): TrackSummary
    suspend fun cloudTracks(owner: ULong): CloudContents
    suspend fun deleteCloudSong(owner: ULong, song: ULong)
    suspend fun matchCloudSong(owner: ULong, song: ULong, target: ULong)
    suspend fun similarTracks(song: ULong): List<TrackSummary>

    suspend fun publicProfile(id: ULong): PublicProfile
    suspend fun profilePlaylists(id: ULong): List<PlaylistSummary>

    suspend fun changeComment(owner: ULong, song: ULong, comment: ULong?, action: String, content: String)

    suspend fun searchTerms(query: String): List<String>

    suspend fun startQrLogin(): LoginQrCode

    suspend fun pollQrLogin(): LoginStatus

    suspend fun signOut()

    suspend fun dialingRegions(): List<DialingRegion>

    suspend fun sendLoginCode(phone: String, country: String)

    suspend fun loginPhoneCode(phone: String, country: String, code: String): LoginStatus.Authorized

    suspend fun loginPhonePassword(
        phone: String,
        country: String,
        password: String,
    ): LoginStatus.Authorized

    suspend fun loginEmail(email: String, password: String): LoginStatus.Authorized

    suspend fun personalizedPlaylists(limit: Int = 12): List<PlaylistSummary>
    suspend fun playlistCategories(): List<PlaylistTag>
    suspend fun browsePlaylists(category: String, featured: Boolean, offset: Int, before: ULong, limit: Int): PlaylistBatch


    suspend fun newSongs(): List<TrackSummary>

    suspend fun personalFm(): List<TrackSummary>

    suspend fun discardFmTrack(owner: ULong, id: ULong, listenedSeconds: UInt)

    suspend fun chartCatalog(): List<PlaylistSummary>

    suspend fun chartTracks(id: ULong): List<TrackSummary> = playlistDetail(id, 0, 3).tracks

    suspend fun recentSongs(): List<TrackSummary>

    suspend fun recentHistory(): List<RecentPlay> = recentSongs().map { RecentPlay(it) }

    suspend fun playStats(): PlayStats?

    suspend fun likedSongs(): LikedSongs

    suspend fun setLiked(owner: ULong, id: ULong, liked: Boolean)
    suspend fun setPlaylistSaved(owner: ULong, id: ULong, saved: Boolean)

    suspend fun userPlaylists(): List<PlaylistSummary>

    suspend fun listenerDetails(owner: ULong): ListenerDetails? = null

    suspend fun searchTracks(keywords: String, offset: Int = 0, limit: Int = 32): List<TrackSummary>

    suspend fun searchPlaylists(keywords: String, offset: Int = 0, limit: Int = 32): List<PlaylistSummary>

    suspend fun searchArtists(keywords: String, offset: Int = 0, limit: Int = 32): List<CatalogEntry>

    suspend fun searchAlbums(keywords: String, offset: Int = 0, limit: Int = 32): List<CatalogEntry>

    suspend fun artistSongs(id: ULong, offset: Int, limit: Int): List<TrackSummary>

    suspend fun artistTopSongs(id: ULong): CatalogDetail

    suspend fun artistAlbums(id: ULong, offset: Int = 0, limit: Int = 24): List<CatalogEntry>

    suspend fun albumDetail(id: ULong): CatalogDetail

    suspend fun playlistDetail(id: ULong, offset: Int = 0, limit: Int = 50): PlaylistDetail

    suspend fun songHearts(id: ULong): Long? = null
    suspend fun songCommentCount(id: ULong): Long? = null

    suspend fun comments(id: ULong, latest: Boolean, page: Int, cursor: String): CommentPage =
        CommentPage(emptyList(), 0, false, null)

    suspend fun commentReplies(id: ULong, parent: ULong, afterMs: Long?): CommentPage =
        CommentPage(emptyList(), 0, false, null)

    suspend fun lyrics(id: ULong): LyricDocument

    suspend fun songQualities(id: ULong): Set<Quality>
    suspend fun prepareStream(id: ULong, quality: Quality) {}
    suspend fun playbackStream(id: ULong, quality: Quality) = streamInfo(id, quality)
    suspend fun streamInfo(id: ULong, quality: Quality = defaultQuality): StreamResolution
}

val TrackSummary.artist
    get() = artists.joinToString(" / ")
val TrackSummary.seconds
    get() = (durationMs / 1000).toInt()

fun timestamp(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

package studio.iey.data

data class TrackSummary(
    val id: ULong,
    val name: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long,
    val coverUrl: String? = null,
)

data class PlaylistSummary(
    val id: ULong,
    val name: String,
    val trackCount: Long,
    val coverUrl: String? = null,
)

data class PlaylistDetail(
    val summary: PlaylistSummary,
    val coverUrl: String?,
    val totalTracks: Int,
    val offset: Int,
    val tracks: List<TrackSummary>,
)

data class WordTiming(val startMs: Long, val durationMs: Long, val text: String)

data class LyricLine(
    val startMs: Long,
    val durationMs: Long?,
    val text: String,
    val words: List<WordTiming>,
    val translation: String?,
)

data class LyricDocument(val lines: List<LyricLine>)

enum class Quality {
    Standard,
    Higher,
    Exhigh,
    Lossless,
    Hires,
    Jyeffect,
    Sky,
    Vivid,
    Jymaster,
}

enum class Availability {
    Playable,
    TrialOnly,
    Unavailable,
    Expired,
}

data class TrialRange(val startMs: Long, val endMs: Long)

data class StreamResolution(
    val songId: ULong,
    val url: String?,
    val actualQuality: Quality?,
    val expiresAtEpochMs: Long?,
    val trialRange: TrialRange?,
    val availability: Availability,
)

data class SearchResult(val tracks: List<TrackSummary>, val playlists: List<PlaylistSummary>)

data class ChartPreview(val playlist: PlaylistSummary, val tracks: List<TrackSummary>)

data class LikedSongs(val ids: Set<ULong>, val tracks: List<TrackSummary>)

data class ListeningRank(val track: TrackSummary, val plays: Long)

data class PlayStats(val secondsByDay: List<Long>, val ranking: List<ListeningRank> = emptyList()) {
    init {
        require(secondsByDay.size == 7 && secondsByDay.all { it >= 0 })
    }

    val totalSeconds
        get() = secondsByDay.sum()
}

data class Listener(val id: ULong, val nickname: String, val avatarUrl: String?)

interface IeyRepository {
    val defaultQuality: Quality
        get() = Quality.Standard

    suspend fun personalizedPlaylists(limit: Int = 12): List<PlaylistSummary>

    suspend fun dailySongs(): List<TrackSummary>

    suspend fun newSongs(): List<TrackSummary>

    suspend fun personalFm(): List<TrackSummary>

    suspend fun toplists(): List<ChartPreview>

    suspend fun recentSongs(): List<TrackSummary>

    suspend fun playStats(): PlayStats?

    suspend fun likedSongs(playlists: List<PlaylistSummary>): LikedSongs

    suspend fun setLiked(id: ULong, liked: Boolean)

    suspend fun userPlaylists(): List<PlaylistSummary>

    suspend fun listener(): Listener? = null

    suspend fun search(keywords: String, offset: Int = 0, limit: Int = 32): SearchResult

    suspend fun playlistDetail(id: ULong, offset: Int = 0, limit: Int = 50): PlaylistDetail

    suspend fun lyrics(id: ULong): LyricDocument

    suspend fun streamInfo(id: ULong, quality: Quality = defaultQuality): StreamResolution
}

val TrackSummary.artist
    get() = artists.joinToString(" / ")
val TrackSummary.seconds
    get() = (durationMs / 1000).toInt()

fun timestamp(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

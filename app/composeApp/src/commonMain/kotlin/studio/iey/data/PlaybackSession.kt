package studio.iey.data

import kotlinx.serialization.Serializable

@Serializable
data class SavedQueue(
    val tracks: List<TrackSummary>,
    val originalIds: List<ULong>? = null,
    val source: String? = null,
    val fetched: Int = 0,
    val manualIds: Set<ULong> = emptySet(),
)

@Serializable
data class Playhead(val songId: ULong, val positionMs: Long)

data class PlaybackSession(val queue: SavedQueue, val head: Playhead)

interface PlaybackSessionStore {
    suspend fun read(owner: String): PlaybackSession?
    suspend fun save(owner: String, value: PlaybackSession)
    suspend fun clear(owner: String)
}

package studio.iey.data

import kotlinx.serialization.Serializable

@Serializable
data class SavedQueue(
    val tracks: List<TrackSummary>,
    val originalIds: List<ULong>? = null,
    val source: String? = null,
    val fetched: Int = 0,
    val manualIds: Set<ULong> = emptySet(),
    // null needs a page from the provider, empty marks a finished queue.
    val playlistOrder: List<ULong>? = null,
    // Original order expressed as positions in tracks. Older saves only have originalIds.
    val originalSlots: List<Int>? = null,
    // Only edited queues need explicit source positions, in pre-shuffle order.
    val sourcePositions: List<Int>? = null,
)

@Serializable
data class Playhead(val songId: ULong, val positionMs: Long, val queueIndex: Int = -1)

data class PlaybackSession(val queue: SavedQueue, val head: Playhead)

interface PlaybackSessionStore : PlaybackHistoryStore, InboxReadStore {
    suspend fun read(owner: String): PlaybackSession?
    suspend fun save(owner: String, value: PlaybackSession)
    suspend fun clear(owner: String)
}

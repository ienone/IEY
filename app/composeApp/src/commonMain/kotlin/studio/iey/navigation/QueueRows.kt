package studio.iey.navigation

import studio.iey.data.SavedQueue
import studio.iey.data.TrackSummary

// The source position follows an occurrence when its playback slot changes.
// Restore sets it before publishing the rows. Manual additions have no source position.
internal class QueueRow(val key: Long, val song: TrackSummary, var sourceIndex: Int = -1)

internal class QueueSongs(val rows: List<QueueRow>) : AbstractList<TrackSummary>() {
    override val size get() = rows.size
    override fun get(index: Int) = rows[index].song

    fun matches(songs: List<TrackSummary>): Boolean {
        if (songs.size != size) return false
        var index = 0
        return songs.all { it === rows[index++].song }
    }
}

internal fun SavedQueue.restoreOrder(rows: List<QueueRow>): List<QueueRow>? {
    originalSlots?.let { slots ->
        if (slots.size != rows.size) return null
        val seen = BooleanArray(rows.size)
        return slots.map { index ->
            if (index !in rows.indices || seen[index]) return null
            seen[index] = true
            rows[index]
        }
    }
    val ids = originalIds?.takeIf { it.size == rows.size } ?: return null
    // A legacy save cannot distinguish identical copies. Consume each saved row once.
    val remaining = mutableMapOf<ULong, ArrayDeque<QueueRow>>()
    for (row in rows) remaining.getOrPut(row.song.id) { ArrayDeque() }.addLast(row)
    return ids.map { remaining[it]?.removeFirstOrNull() ?: return null }
}

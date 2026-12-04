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

// A drag publishes many orders. Copy only the blocks it crosses so readers of
// previous orders can keep their snapshots. Untouched queues stay ordinary lists.
private const val BlockSize = 128

private class QueueBlocks(val blocks: Array<Array<QueueRow>>, override val size: Int) :
    AbstractList<QueueRow>(), RandomAccess {
    override fun get(index: Int) = blocks[index / BlockSize][index % BlockSize]
}

internal fun List<QueueRow>.moveRow(from: Int, to: Int, start: Int = 0): List<QueueRow> {
    if (from == to) return this
    val original = (this as? QueueBlocks)?.blocks
    val blocks = original?.copyOf() ?: Array((size - 1) / BlockSize + 1) { block ->
        val offset = block * BlockSize
        Array(minOf(BlockSize, size - offset)) { get(offset + it) }
    }
    fun position(index: Int) = (start + index) % size
    val step = if (from < to) 1 else -1
    var index = from
    while (true) {
        val slot = position(index)
        val block = slot / BlockSize
        if (blocks[block] === original?.get(block)) blocks[block] = blocks[block].copyOf()
        // Shift each contiguous run in bulk. Only its last slot reads across
        // a block boundary (or wraps past the end of the queue).
        val part = blocks[block]
        val offset = slot % BlockSize
        val shift = (to - index).coerceIn(-offset, part.lastIndex - offset)
        val end = offset + shift
        if (shift > 0) part.copyInto(part, offset, offset + 1, end + 1)
        if (shift < 0) part.copyInto(part, end + 1, end, offset)
        index += shift
        part[end] = get(position(if (index == to) from else index + step))
        if (index == to) break
        index += step
    }
    return QueueBlocks(blocks, size)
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

package studio.iey.navigation

import studio.iey.data.PlaybackSession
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

internal data class RestoredQueue(
    val slot: Int, val originals: List<Int>?, val position: Long, val ended: Boolean,
)

internal expect fun restoreQueue(saved: PlaybackSession): RestoredQueue?
internal expect fun shuffledSlots(size: Int, current: Int): List<Int>
internal expect fun skipSlot(size: Int, current: Int, delta: Int, radio: Boolean, inOrder: Boolean): Int
internal expect fun insertionSlot(size: Int, anchor: Int, next: Boolean, inOrder: Boolean): Int
internal expect fun originalTarget(from: Int, target: Int, movingForward: Boolean): Int

internal fun List<QueueRow>.shuffleRows(current: Int = -1) = shuffledSlots(size, current).map(::get)

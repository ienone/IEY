package studio.iey.navigation

import studio.iey.data.PlaybackSession
import studio.iey.data.PlaybackMode
import studio.iey.bindings.Entry
import studio.iey.bindings.Order
import studio.iey.bindings.PlaybackQueue
import studio.iey.bindings.QueueCommands

internal fun restoreQueue(saved: PlaybackSession): RestoredQueue? {
    val data = saved.queue
    val head = saved.head
    val order = studio.iey.bindings.restoreQueue(data.tracks.map { it.id }, head.songId, head.queueIndex,
        data.source == "fm", data.originalSlots, data.originalIds) ?: return null
    val point = studio.iey.bindings.resumePoint(head.positionMs, data.tracks[order.slot].durationMs)
    return RestoredQueue(order.slot, order.originals, point.position, point.ended)
}

private fun QueueRow.entry() = Entry(key, song.id)
private fun Order.project(input: List<QueueRow>): QueueOrder {
    val entries = input.associateBy { it.key }
    return QueueOrder(keys.map(entries::getValue), original?.map(entries::getValue), slot)
}

internal class Timeline {
    private val queue = PlaybackQueue()
    private val handle = queue.handle()
    fun replace(rows: List<QueueRow>, slot: Int, mode: PlaybackMode, radio: Boolean,
                original: List<Int>? = null, manual: List<ULong> = emptyList()) =
        queue.replace(rows.map { it.entry() }, slot, mode.native(), radio, original, manual).project(rows)
    fun mode(rows: List<QueueRow>, mode: PlaybackMode) = queue.changeMode(mode.native()).project(rows)
    fun select(slot: Int) = queue.select(slot)
    fun step(delta: Int) = queue.step(delta)
    fun append(rows: List<QueueRow>, batch: List<QueueRow>) =
        queue.append(batch.map { it.entry() }).project(rows + batch)
    fun enqueue(rows: List<QueueRow>, added: QueueRow, next: Boolean, detached: QueueRow?) =
        queue.enqueue(added.entry(), next, detached?.entry())?.project(rows + listOfNotNull(added, detached))
    fun clear(rows: List<QueueRow>, detached: QueueRow?) =
        queue.clearPending(detached?.entry())?.project(if (detached == null) rows else rows + detached)
    fun remove(rows: List<QueueRow>, pending: Int) = queue.remove(pending)?.project(rows)
    fun undo(rows: List<QueueRow>, removed: QueueRow) = queue.undo(removed.key)?.project(rows + removed)
    fun move(from: Int, to: Int): QueueMove? {
        val result = QueueCommands.iey_queue_move(handle, from, to)
        return if (result == Long.MIN_VALUE) null else QueueMove((result shr 32).toInt(), result.toInt())
    }
}

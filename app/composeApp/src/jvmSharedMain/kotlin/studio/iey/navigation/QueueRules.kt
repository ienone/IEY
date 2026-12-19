package studio.iey.navigation

import studio.iey.data.PlaybackSession
import studio.iey.data.PlaybackMode
import studio.iey.bindings.Entry
import studio.iey.bindings.Order
import studio.iey.bindings.PlaybackQueue
import studio.iey.bindings.QueueCommands

internal actual fun restoreQueue(saved: PlaybackSession): RestoredQueue? {
    val data = saved.queue
    val head = saved.head
    val order = studio.iey.bindings.restoreQueue(data.tracks.map { it.id }, head.songId, head.queueIndex,
        data.source == "fm", data.originalSlots, data.originalIds) ?: return null
    val point = studio.iey.bindings.resumePoint(head.positionMs, data.tracks[order.slot].durationMs)
    return RestoredQueue(order.slot, order.originals, point.position, point.ended)
}

internal actual fun skipSlot(size: Int, current: Int, delta: Int, radio: Boolean, inOrder: Boolean) =
    studio.iey.bindings.skipSlot(size, current, delta, radio, inOrder)

private fun QueueRow.entry() = Entry(key, song.id)
private fun Order.project(input: List<QueueRow>): QueueOrder {
    val entries = input.associateBy { it.key }
    return QueueOrder(keys.map(entries::getValue), original?.map(entries::getValue), slot)
}

internal actual fun createTimeline(): Timeline = object : Timeline {
    private val queue = PlaybackQueue()
    private val handle = queue.handle()
    override fun replace(rows: List<QueueRow>, slot: Int, mode: PlaybackMode, radio: Boolean,
                         original: List<Int>?, manual: List<ULong>) =
        queue.replace(rows.map { it.entry() }, slot, mode.native(), radio, original, manual).project(rows)
    override fun mode(rows: List<QueueRow>, mode: PlaybackMode) = queue.changeMode(mode.native()).project(rows)
    override fun select(slot: Int) = QueueCommands.iey_queue_select(handle, slot) != 0
    override fun step(delta: Int) = QueueCommands.iey_queue_step(handle, delta)
    override fun append(rows: List<QueueRow>, batch: List<QueueRow>) =
        queue.append(batch.map { it.entry() }).project(rows + batch)
    override fun enqueue(rows: List<QueueRow>, added: QueueRow, next: Boolean, detached: QueueRow?) =
        queue.enqueue(added.entry(), next, detached?.entry())?.project(rows + listOfNotNull(added, detached))
    override fun clear(rows: List<QueueRow>, detached: QueueRow?) =
        queue.clearPending(detached?.entry())?.project(if (detached == null) rows else rows + detached)
    override fun remove(rows: List<QueueRow>, pending: Int) = queue.remove(pending)?.project(rows)
    override fun undo(rows: List<QueueRow>, removed: QueueRow) = queue.undo(removed.key)?.project(rows + removed)
    override fun move(from: Int, to: Int): QueueMove? {
        val result = QueueCommands.iey_queue_move(handle, from, to)
        return if (result == Long.MIN_VALUE) null else QueueMove((result shr 32).toInt(), result.toInt())
    }
}

package studio.iey.navigation

import studio.iey.data.PlaybackSession

internal actual fun restoreQueue(saved: PlaybackSession): RestoredQueue? {
    val data = saved.queue
    val head = saved.head
    val order = studio.iey.bindings.restoreQueue(data.tracks.map { it.id }, head.songId, head.queueIndex,
        data.source == "fm", data.originalSlots, data.originalIds) ?: return null
    val point = studio.iey.bindings.resumePoint(head.positionMs, data.tracks[order.slot].durationMs)
    return RestoredQueue(order.slot, order.originals, point.position, point.ended)
}

internal actual fun shuffledSlots(size: Int, current: Int) = studio.iey.bindings.shuffledSlots(size, current)
internal actual fun skipSlot(size: Int, current: Int, delta: Int, radio: Boolean, inOrder: Boolean) =
    studio.iey.bindings.skipSlot(size, current, delta, radio, inOrder)
internal actual fun insertionSlot(size: Int, anchor: Int, next: Boolean, inOrder: Boolean) =
    studio.iey.bindings.insertionSlot(size, anchor, next, inOrder)
internal actual fun originalTarget(from: Int, target: Int, movingForward: Boolean) =
    studio.iey.bindings.originalTarget(from, target, movingForward)

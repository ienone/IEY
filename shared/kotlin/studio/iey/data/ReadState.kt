package studio.iey.data

import studio.iey.bindings.Receipts

private fun InboxState.snapshot() = Receipts(marks, counts.mapKeys { it.key.name })

private fun Receipts.state() = ReadState(marks, counts.mapKeys { InboxSection.valueOf(it.key) })

internal fun InboxState.received(raw: Map<InboxSection, Int>) =
    studio.iey.bindings.received(snapshot(), raw.mapKeys { it.key.name }).state()

internal fun InboxState.readThrough(id: ULong, through: Long, hide: Boolean, latest: Letter?) =
    studio.iey.bindings.readThrough(snapshot(), id, through, hide, latest?.time, latest?.unread ?: 0).state()

internal fun InboxState.acknowledged(tab: InboxSection?, allAt: Long?) =
    studio.iey.bindings.acknowledged(snapshot(), tab?.name, allAt, InboxSection.entries.map { it.name }).state()

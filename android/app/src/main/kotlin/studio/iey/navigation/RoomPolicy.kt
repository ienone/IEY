package studio.iey.navigation

import studio.iey.bindings.Invitation
import studio.iey.bindings.MultiSample
import studio.iey.data.*

internal data class HeartbeatPlan(val delayMs: Long, val retries: UInt, val checking: Boolean)

internal data class OutgoingPlayback(val queue: List<ULong>?, val sequence: ULong)
internal data class PairDecision(val changed: Boolean, val play: Boolean)
internal data class MultiDecision(
    val changed: Boolean, val newEntry: Boolean, val newVersion: Boolean, val endAfterMs: Long?,
    val align: Boolean, val checkPreview: Boolean, val realign: Boolean,
)
internal data class ChatResult(val messages: List<Letter>, val unread: Int, val cursor: String?)
internal interface RoomSessionState {
    fun resetChat()
    fun revokeMessage(id: String)
    fun mergeMessages(previous: List<Letter>, batch: List<Letter>, history: Boolean, reading: Boolean,
                      pair: Boolean, cursor: String?, more: Boolean): ChatResult
    fun attach(owner: ULong?, room: String?): Boolean
    fun begin(): ULong
    fun finish()
    fun pending(): Int
    fun ticket(): ULong
    fun applicable(ticket: ULong): Boolean
    fun sequence(now: ULong): ULong
    fun outgoing(song: ULong, songs: List<TrackSummary>, now: ULong): OutgoingPlayback
    fun publish(ids: List<ULong>)
    fun order(): List<ULong>
    fun poll(ticket: ULong, snapshot: RoomSnapshot): PairDecision?
    fun position(command: RoomPlayback, duration: Long): Long
    fun acknowledge(ticket: ULong, sequence: ULong)
    fun ended(entry: String, solo: Boolean)
    fun awaiting(): Boolean
    fun pause(value: Boolean)
    fun paused(): Boolean
    fun aligned()
    fun confirmPreview(entry: String): Boolean
    fun sample(entry: String?, version: String?, time: Long, elapsed: Long, duration: Long?, position: Long,
               previewWithOthers: Boolean, playing: Boolean, different: Boolean, force: Boolean): MultiDecision?
}

internal fun invitationLink(invite: RoomInvitation) =
    studio.iey.bindings.invitationLink(Invitation(invite.room, invite.inviter, invite.multi))
internal fun parseInvitation(raw: String) =
    studio.iey.bindings.parseInvitation(raw)?.let { RoomInvitation(it.room, it.inviter, it.multi) }

internal fun heartbeatPlan(interval: Long, remaining: Long?, awaiting: Boolean, retries: UInt) =
    studio.iey.bindings.heartbeat(interval, remaining, awaiting, retries).let { HeartbeatPlan(it.delayMs, it.retries, it.checking) }

internal fun MultiRoom.participants(me: Listener, roster: List<Correspondent>): List<Correspondent> {
    val people = users + Correspondent(me.id, me.nickname, me.avatarUrl) + roster
    return studio.iey.bindings.participantSlots(people.map { it.id }, users.size.toUInt(), count, reportedCount)
        .map { people[it.toInt()] }
}

internal fun MultiRoom.soloSkip(me: ULong, sameSong: Boolean, paused: Boolean, busy: Boolean) =
    studio.iey.bindings.soloSkip(reportedCount, count, users.map { it.id }, me, sameSong, paused, busy)

internal fun createRoomSession(): RoomSessionState = object : RoomSessionState {
    private val core = studio.iey.bindings.RoomSession()
    override fun resetChat() = core.resetChat()
    override fun revokeMessage(id: String) = core.revokeMessage(id)
    override fun mergeMessages(previous: List<Letter>, batch: List<Letter>, history: Boolean, reading: Boolean,
                               pair: Boolean, cursor: String?, more: Boolean): ChatResult {
        val rows = batch.map { line ->
            val key = if (pair) line.messageId ?: line.roomKey else line.roomKey
            studio.iey.bindings.ChatRow(key, line.time, line.sender?.id, line.songId != null)
        }
        val result = core.mergeMessages(studio.iey.bindings.ChatPage(rows, history, reading, pair, cursor, more))
        val messages = result.slots.map {
            val slot = it.toInt()
            if (slot < previous.size) previous[slot] else batch[slot - previous.size]
        }
        return ChatResult(messages, result.unread.toInt(), result.cursor)
    }
    override fun attach(owner: ULong?, room: String?) = core.attach(owner, room)
    override fun begin() = core.begin()
    override fun finish() = core.finish()
    override fun pending() = core.pending().toInt()
    override fun ticket() = core.ticket()
    override fun applicable(ticket: ULong) = core.applicable(ticket)
    override fun sequence(now: ULong) = core.sequence(now)
    override fun outgoing(song: ULong, songs: List<TrackSummary>, now: ULong) =
        core.outgoing(song, songs.map { it.id }, now).let { OutgoingPlayback(it.queue, it.sequence) }
    override fun publish(ids: List<ULong>) = core.publish(ids)
    override fun order() = core.order()
    override fun poll(ticket: ULong, snapshot: RoomSnapshot) =
        core.poll(ticket, snapshot.order, snapshot.playback?.sender ?: 0uL, snapshot.playback?.sequence ?: 0uL)
            ?.let { PairDecision(it.changed, it.play) }
    override fun position(command: RoomPlayback, duration: Long) =
        studio.iey.bindings.remotePosition(command.sequence, command.position, roomEpochMillis(), command.playing, duration)
    override fun acknowledge(ticket: ULong, sequence: ULong) = core.acknowledge(ticket, sequence)
    override fun ended(entry: String, solo: Boolean) = core.ended(entry, solo)
    override fun awaiting() = core.awaiting()
    override fun pause(value: Boolean) = core.pause(value)
    override fun paused() = core.paused()
    override fun aligned() = core.aligned()
    override fun confirmPreview(entry: String) = core.confirmPreview(entry)
    override fun sample(entry: String?, version: String?, time: Long, elapsed: Long, duration: Long?, position: Long,
                        previewWithOthers: Boolean, playing: Boolean, different: Boolean, force: Boolean) =
        core.sample(MultiSample(entry, version, time, elapsed, duration, position, previewWithOthers,
            playing, different, force))?.let {
            MultiDecision(it.changed, it.newEntry, it.newVersion, it.endAfterMs, it.align, it.checkPreview, it.realign)
        }
}

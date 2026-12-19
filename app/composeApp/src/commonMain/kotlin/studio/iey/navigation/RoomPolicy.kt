package studio.iey.navigation

import studio.iey.data.*

internal data class HeartbeatPlan(val delayMs: Long, val retries: UInt, val checking: Boolean)
internal expect fun invitationLink(invite: RoomInvitation): String
internal expect fun parseInvitation(raw: String): RoomInvitation?
internal expect fun heartbeatPlan(interval: Long, remaining: Long?, awaiting: Boolean, retries: UInt): HeartbeatPlan
internal expect fun MultiRoom.participants(me: Listener, roster: List<Correspondent>): List<Correspondent>
internal expect fun MultiRoom.soloSkip(me: ULong, sameSong: Boolean, paused: Boolean, busy: Boolean): Boolean

internal data class OutgoingPlayback(val queue: List<ULong>?, val sequence: ULong)
internal data class PairDecision(val changed: Boolean, val play: Boolean)
internal data class MultiDecision(
    val changed: Boolean, val newEntry: Boolean, val newVersion: Boolean, val endAfterMs: Long?,
    val align: Boolean, val checkPreview: Boolean, val realign: Boolean,
)
internal expect fun createRoomSession(): RoomSessionState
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

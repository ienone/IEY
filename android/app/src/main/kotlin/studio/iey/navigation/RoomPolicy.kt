package studio.iey.navigation

import studio.iey.bindings.Invitation
import studio.iey.bindings.RoomSession
import studio.iey.data.*

internal data class ChatResult(val messages: List<Letter>, val unread: Int, val cursor: String?)

internal fun invitationLink(invite: RoomInvitation) =
    studio.iey.bindings.invitationLink(Invitation(invite.room, invite.inviter, invite.multi))
internal fun parseInvitation(raw: String) =
    studio.iey.bindings.parseInvitation(raw)?.let { RoomInvitation(it.room, it.inviter, it.multi) }

internal fun MultiRoom.participants(me: Listener, roster: List<Correspondent>): List<Correspondent> {
    val people = users + Correspondent(me.id, me.nickname, me.avatarUrl) + roster
    return studio.iey.bindings.participantSlots(people.map { it.id }, users.size.toUInt(), count, reportedCount)
        .map { people[it.toInt()] }
}

internal fun MultiRoom.soloSkip(me: ULong, sameSong: Boolean, paused: Boolean, busy: Boolean) =
    studio.iey.bindings.soloSkip(reportedCount, count, users.map { it.id }, me, sameSong, paused, busy)

internal fun RoomSession.mergeMessages(previous: List<Letter>, batch: List<Letter>, history: Boolean, reading: Boolean,
    pair: Boolean, cursor: String?, more: Boolean): ChatResult {
    val rows = batch.map { line ->
        val key = if (pair) line.messageId ?: line.roomKey else line.roomKey
        studio.iey.bindings.ChatRow(key, line.time, line.sender?.id, line.songId != null)
    }
    val result = mergeMessages(studio.iey.bindings.ChatPage(rows, history, reading, pair, cursor, more))
    val messages = result.slots.map {
        val slot = it.toInt()
        if (slot < previous.size) previous[slot] else batch[slot - previous.size]
    }
    return ChatResult(messages, result.unread.toInt(), result.cursor)
}

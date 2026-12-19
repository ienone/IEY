package studio.iey.navigation

import studio.iey.data.*
import studio.iey.bindings.Invitation
import studio.iey.bindings.RoomSample

internal actual fun invitationLink(invite: RoomInvitation) =
    studio.iey.bindings.invitationLink(Invitation(invite.room, invite.inviter, invite.multi))
internal actual fun parseInvitation(raw: String) =
    studio.iey.bindings.parseInvitation(raw)?.let { RoomInvitation(it.room, it.inviter, it.multi) }

internal actual fun heartbeatPlan(interval: Long, remaining: Long?, awaiting: Boolean, retries: UInt) =
    studio.iey.bindings.heartbeat(interval, remaining, awaiting, retries).let { HeartbeatPlan(it.delayMs, it.retries, it.checking) }

internal actual fun MultiRoom.participants(me: Listener, roster: List<Correspondent>): List<Correspondent> {
    val people = users + Correspondent(me.id, me.nickname, me.avatarUrl) + roster
    return studio.iey.bindings.participantSlots(people.map { it.id }, users.size.toUInt(), count, reportedCount)
        .map { people[it.toInt()] }
}

internal actual fun acceptCommand(command: RoomPlayback, last: ULong, me: ULong, hasInput: Boolean) =
    studio.iey.bindings.acceptCommand(command.sequence, last, command.sender, me, hasInput)
internal actual fun MultiRoom.soloSkip(me: ULong, sameSong: Boolean, paused: Boolean, busy: Boolean) =
    studio.iey.bindings.soloSkip(reportedCount, count, users.map { it.id }, me, sameSong, paused, busy)

internal actual fun roomAlignment(
    time: Long, elapsed: Long, duration: Long?, position: Long, ended: Boolean, previewWithOthers: Boolean,
    paused: Boolean, playing: Boolean, changed: Boolean, force: Boolean,
) = studio.iey.bindings.alignment(RoomSample(time, elapsed, duration, position, ended, previewWithOthers,
    paused, playing, changed, force)).let { RoomAlignment(it.endAfterMs, it.align) }

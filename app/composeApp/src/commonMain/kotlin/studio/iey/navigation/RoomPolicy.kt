package studio.iey.navigation

import studio.iey.data.*

internal data class HeartbeatPlan(val delayMs: Long, val retries: UInt, val checking: Boolean)
internal data class RoomAlignment(val endAfterMs: Long?, val align: Boolean)
internal expect fun invitationLink(invite: RoomInvitation): String
internal expect fun parseInvitation(raw: String): RoomInvitation?
internal expect fun heartbeatPlan(interval: Long, remaining: Long?, awaiting: Boolean, retries: UInt): HeartbeatPlan
internal expect fun MultiRoom.participants(me: Listener, roster: List<Correspondent>): List<Correspondent>
internal expect fun acceptCommand(command: RoomPlayback, last: ULong, me: ULong, hasInput: Boolean): Boolean
internal expect fun MultiRoom.soloSkip(me: ULong, sameSong: Boolean, paused: Boolean, busy: Boolean): Boolean
internal expect fun roomAlignment(
    time: Long, elapsed: Long, duration: Long?, position: Long, ended: Boolean, previewWithOthers: Boolean,
    paused: Boolean, playing: Boolean, changed: Boolean, force: Boolean,
): RoomAlignment

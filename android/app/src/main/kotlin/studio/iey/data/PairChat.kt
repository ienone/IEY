package studio.iey.data

import kotlinx.coroutines.flow.Flow
import studio.iey.bindings.MultiReply
import studio.iey.bindings.PairEnvelope
import studio.iey.bindings.checkedPairLine

// The music room and the IM chatroom have independent identifiers.
internal data class PairTarget(
    val room: String, val chat: String, val createdMs: Long?, val self: Correspondent, val peer: Correspondent?,
)

internal sealed interface PairEvent {
    data class Connected(val ready: Boolean) : PairEvent
    data class Lines(val items: List<Letter>, val history: Boolean = false) : PairEvent
    data class Revoked(val id: String) : PairEvent
}

// A server-initiated removal, including a login on another device, is terminal.
internal class PairChatEnded : Exception()

internal interface PairChat {
    fun events(target: PairTarget, access: MultiReply.Access): Flow<PairEvent>
    suspend fun send(target: PairTarget, text: String): Letter
}

// Do not import another session's history if the provider has reused a chatroom.
// Older official clients encode extension objects as JSON strings.
internal fun PairTarget.line(
    channel: String?, id: String?, fromSelf: Boolean, text: String?, time: Long,
    extension: String?, history: Boolean,
): Letter? {
    val sender = if (fromSelf) self else peer ?: return null
    val line = checkedPairLine(PairEnvelope(room, chat, createdMs, sender.id, channel, id,
        text ?: return null, time, extension, history)) ?: return null
    return Letter(sender, line.text, line.time, messageId = line.id)
}

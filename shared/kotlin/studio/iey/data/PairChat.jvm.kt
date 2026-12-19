package studio.iey.data

import studio.iey.bindings.PairEnvelope
import studio.iey.bindings.checkedPairLine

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

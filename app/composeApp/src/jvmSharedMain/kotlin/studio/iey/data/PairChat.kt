package studio.iey.data

import studio.iey.bindings.PairEnvelope
import studio.iey.bindings.checkedPairLine

internal actual fun PairTarget.line(
    channel: String?, id: String?, fromSelf: Boolean, text: String?, time: Long,
    extension: String?, history: Boolean,
): Letter? {
    val sender = if (fromSelf) self else peer ?: return null
    val line = checkedPairLine(PairEnvelope(room, chat, createdMs, sender.id, channel, id,
        text ?: return null, time, extension, history)) ?: return null
    return Letter(sender, line.text, line.time, messageId = line.id)
}

package studio.iey.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.*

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
    fun events(target: PairTarget, access: JsonObject): Flow<PairEvent>
    suspend fun send(target: PairTarget, text: String): Letter
}

// Do not import another session's history if the provider has reused a chatroom.
// Older official clients encode extension objects as JSON strings.
internal fun PairTarget.line(
    channel: String?, id: String?, fromSelf: Boolean, text: String?, time: Long,
    extension: String?, history: Boolean,
): Letter? {
    if (channel != chat || time <= 0 || text.isNullOrBlank()) return null
    if (createdMs != null && time < createdMs) return null
    val ext = extension?.takeIf { it.isNotBlank() }?.let {
        runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() ?: return null
    } ?: JsonObject(emptyMap())
    val client = ext.obj("clientExt")
    if (client.text("bizType")?.let { it != "listenTogether" } == true) return null
    if (client.text("ltType")?.let { it != "FRIEND" } == true) return null
    val origin = client.text("roomId") ?: ext.text("roomId")
    if (origin != null && origin != room) return null
    val sender = if (fromSelf) self else peer ?: return null
    val remoteId = ext.obj("serverExt").id("userId") ?: ext.id("userId")
    if (remoteId != null && remoteId != sender.id) return null
    if (history && origin == null && (createdMs == null || remoteId == null)) return null
    return Letter(sender, text, time, messageId = id?.takeIf { it.isNotBlank() } ?: client.text("clientMsgId"))
}

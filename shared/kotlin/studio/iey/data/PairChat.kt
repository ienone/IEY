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

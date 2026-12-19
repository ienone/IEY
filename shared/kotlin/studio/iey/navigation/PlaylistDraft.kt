package studio.iey.navigation

import androidx.compose.runtime.*
import kotlin.uuid.Uuid
import studio.iey.data.*

internal class PlaylistDraft(val destination: PlaylistDestination?) {
    var name by mutableStateOf("")
    var privateList by mutableStateOf(true)
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    private val draftId = Uuid.random().toString()

    suspend fun submit(owner: ULong, editor: PlaylistEditor) =
        editor.createPlaylist(owner, name, privateList, draftId)
}

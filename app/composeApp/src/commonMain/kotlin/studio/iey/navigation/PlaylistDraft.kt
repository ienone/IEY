package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import studio.iey.data.*

internal class PlaylistDraft(val destination: PlaylistDestination?) {
    var name by mutableStateOf("")
    var privateList by mutableStateOf(true)
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    private var attempted: Pair<String, Boolean>? = null
    private var before: Set<ULong> = emptySet()

    suspend fun submit(owner: ULong, repository: IeyRepository, editor: PlaylistEditor): PlaylistSummary {
        val title = name.trim()
        val intent = title to privateList
        fun candidates(lists: List<PlaylistSummary>) =
            lists.filter { it.libraryKind == PlaylistKind.Created && !it.isLikedPlaylist && it.name == title }
        fun recovered(lists: List<PlaylistSummary>) = candidates(lists).filterNot { it.id in before }.let { matches ->
            check(matches.size <= 1) { "Multiple new playlists share this name" }
            matches.singleOrNull()
        }
        val lists = repository.userPlaylists()
        if (attempted == intent) recovered(lists)?.let { return it }
        before = candidates(lists).mapTo(mutableSetOf()) { it.id }
        attempted = intent
        return try {
            editor.createPlaylist(owner, title, privateList)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // Creation can commit upstream before the response reaches the device.
            recovered(repository.userPlaylists()) ?: throw error
        }
    }
}

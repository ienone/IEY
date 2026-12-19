package studio.iey.navigation

import androidx.compose.runtime.*
import androidx.navigation3.runtime.NavKey
import studio.iey.data.*
import studio.iey.feature.CommentDrafts
import studio.iey.feature.SettingsPane

internal data class ListeningReturn(
    val pane: ListeningPane?, val song: TrackSummary?,
    val peer: Correspondent?, val playerPage: Int, val expanded: Boolean,
    val scrollIndex: Int, val scrollOffset: Int,
    val comments: CommentDrafts?,
) {
    val fromDetails get() = expanded && pane == null && playerPage == 2 && song != null
}
internal sealed class PageVisit(val route: String, val id: Long) : NavKey {
    var listeningReturn: ListeningReturn? = null
    class Home(id: Long) : PageVisit(Tab.Home.name, id)
    class Discover(id: Long) : PageVisit(Tab.Discover.name, id)
    class Search(id: Long) : PageVisit(Tab.Search.name, id)
    class Profile(id: Long) : PageVisit(Tab.Profile.name, id)
    class Settings(id: Long, val pane: SettingsPane?) : PageVisit(pane?.route ?: "settings", id) {
        var selected by mutableStateOf(pane)
        var dualPane by mutableStateOf(false)
        val hasLocalDetail get() = !dualPane && pane == null && selected != null
    }
    class Saved(id: Long, val media: SavedMedia) : PageVisit(media.route, id)
    class Daily(id: Long) : PageVisit("daily", id)
    class Stats(id: Long) : PageVisit("stats", id)
    class Device(id: Long) : PageVisit("device", id)
    class Collection(id: Long, val liked: Boolean) : PageVisit(if (liked) "liked" else "recent", id)
    class UserPlaylists(id: Long) : PageVisit("userplaylists", id)
    class NewSongs(id: Long) : PageVisit("new", id)

    sealed class Remote(route: String, id: Long) : PageVisit(route, id)
    class Cloud(id: Long) : Remote("cloud", id)
    class Similar(id: Long, val songId: ULong) : Remote("similar/$songId", id)
    class SharedSong(id: Long, val songId: ULong) : Remote("shared-song/$songId", id)
    class Heart(id: Long, val playlistId: ULong, val songId: ULong) : Remote("heart/$playlistId/$songId", id)

    class Person(id: Long, val user: ULong) : PageVisit("user/$user", id) {
        var seed by mutableStateOf<Correspondent?>(null)
        var profile by mutableStateOf<kotlinx.serialization.json.JsonObject?>(null)
        var lists by mutableStateOf<List<PlaylistSummary>?>(null)
    }
    var restoreSource by mutableStateOf<String?>(null)
    var sourceIndex = -1
    var locate by mutableStateOf<ULong?>(null)
    var collapsedBar = 0f

    class Plaza(id: Long, val browser: PlaylistDiscovery) : PageVisit("playlists", id)

    class Artist(id: Long, val browser: ArtistBrowse) : PageVisit("artist/${browser.id}", id)

    class Album(id: Long, val albumId: ULong) : PageVisit("album/$albumId", id) {
        var detail by mutableStateOf<CatalogDetail?>(null)
    }

    class Playlist(id: Long, val playlistId: ULong) : PageVisit("list/$playlistId", id) {
        var detail by mutableStateOf<PlaylistDetail?>(null)
        var wanted by mutableIntStateOf(PageSize)
        var revision by mutableIntStateOf(0)
        companion object { const val PageSize = 50 }
    }
}

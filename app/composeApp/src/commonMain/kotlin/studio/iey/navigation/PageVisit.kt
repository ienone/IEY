package studio.iey.navigation

import androidx.compose.runtime.*
import studio.iey.data.CatalogDetail
import studio.iey.data.PlaylistDetail

internal open class PageVisit(val route: String, val id: Long) {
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

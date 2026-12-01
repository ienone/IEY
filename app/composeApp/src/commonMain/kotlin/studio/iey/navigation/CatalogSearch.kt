package studio.iey.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.*
import studio.iey.data.*

internal class CatalogSearch(val query: String, repository: IeyRepository) {
    val songScroll = LazyListState()
    val playlistScroll = LazyStaggeredGridState()
    val artistScroll = LazyGridState()
    val albumScroll = LazyGridState()
    val songs = CatalogPage(TrackSummary::id) { offset, limit -> repository.searchTracks(query, offset, limit) }
    val playlists = CatalogPage(PlaylistSummary::id) { offset, limit -> repository.searchPlaylists(query, offset, limit) }
    var exactArtist by mutableStateOf<CatalogEntry?>(null)
        private set
    var exactArtistSongs by mutableStateOf<List<String>?>(null)
    val playlistSamples = mutableStateMapOf<ULong, List<TrackSummary>>()
    val openSamples = mutableStateListOf<ULong>()
    val artists = CatalogPage(CatalogEntry::id) { offset, limit ->
        repository.searchArtists(query, offset, limit).also { rows ->
            if (offset == 0) exactArtist = rows.singleOrNull { it.name.trim().equals(query, ignoreCase = true) }
        }
    }
    val albums = CatalogPage(CatalogEntry::id) { offset, limit -> repository.searchAlbums(query, offset, limit) }
}

internal class CatalogPage<T>(
    private val id: (T) -> ULong,
    private val fetch: suspend (Int, Int) -> List<T>,
) {
    var items by mutableStateOf(emptyList<T>())
        private set
    var complete by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var offset by mutableIntStateOf(0)
        private set

    suspend fun loadMore() {
        if (loading || complete) return
        loading = true
        failed = false
        try {
            val limit = 24
            request({ fetch(offset, limit) }, { page ->
                val combined = (items + page).distinctBy(id)
                // Some upstream searches repeat the final page even as the raw offset advances.
                complete = page.size < limit || combined.size == items.size
                items = combined
                offset += page.size
            }, { failed = true })
        } finally {
            loading = false
        }
    }
}

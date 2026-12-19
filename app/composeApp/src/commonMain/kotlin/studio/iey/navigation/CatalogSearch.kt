package studio.iey.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import studio.iey.data.*

internal class CatalogSearch(val query: String, repository: IeyRepository) {
    val overviewScroll by lazy { LazyListState() }
    val lyricScroll by lazy { LazyListState() }
    val lyricSongs = catalogList(TrackSummary::id) { offset, limit ->
        (repository as MoreDiscovery).lyricSearch(query, offset, limit)
    }
    val songScroll by lazy { LazyListState() }
    val playlistScroll by lazy { LazyStaggeredGridState() }
    val artistScroll by lazy { LazyGridState() }
    val albumScroll by lazy { LazyGridState() }
    val songs = catalogList(TrackSummary::id) { offset, limit -> repository.searchTracks(query, offset, limit) }
    val playlists = catalogList(PlaylistSummary::id) { offset, limit -> repository.searchPlaylists(query, offset, limit) }
    var exactArtist by mutableStateOf<CatalogEntry?>(null)
        private set
    var exactArtistSongs by mutableStateOf<List<String>?>(null)
    val playlistSamples = mutableStateMapOf<ULong, List<TrackSummary>>()
    val openSamples = mutableStateListOf<ULong>()
    val artists = catalogList(CatalogEntry::id) { offset, limit ->
        repository.searchArtists(query, offset, limit).also { rows ->
            if (offset == 0) exactArtist = rows.singleOrNull { it.name.trim().equals(query, ignoreCase = true) }
        }
    }
    val albums = catalogList(CatalogEntry::id) { offset, limit -> repository.searchAlbums(query, offset, limit) }
}

internal fun <T> catalogList(id: (T) -> ULong, fetch: suspend (Int, Int) -> List<T>) = CatalogPage(id) { offset, limit ->
    val items = fetch(offset, limit)
    CatalogSlice(items, items.size == limit)
}

internal class SavedCatalogLibrary(val owner: ULong, private val repository: SavedCatalogRepository) {
    private fun newPage(kind: SavedMedia) =
        CatalogPage(CatalogEntry::id) { offset, limit -> repository.savedCatalog(kind, offset, limit) }
    val pages = SavedMedia.entries.map { it to newPage(it) }.toMutableStateMap()
    val scrolls = SavedMedia.entries.associateWith { LazyGridState() }
    private val membership = mutableStateMapOf<Pair<SavedMedia, ULong>, Boolean>()
    private val editing = mutableStateMapOf<Pair<SavedMedia, ULong>, Boolean>()

    fun isSaved(kind: SavedMedia, id: ULong): Boolean? {
        membership[kind to id]?.let { return it }
        val page = pages.getValue(kind)
        return when {
            page.items.any { it.id == id } -> true
            page.complete -> false
            else -> null
        }
    }

    fun isEditing(kind: SavedMedia, id: ULong) = editing.containsKey(kind to id)

    suspend fun readMembership(kind: SavedMedia, id: ULong) {
        if (isSaved(kind, id) != null) return
        val saved = repository.catalogSaved(kind, id)
        if (isSaved(kind, id) == null) membership[kind to id] = saved
    }

    suspend fun setSaved(kind: SavedMedia, id: ULong, saved: Boolean) {
        val key = kind to id
        val current = isSaved(kind, id) ?: return
        if (current == saved || isEditing(kind, id)) return
        editing[key] = true
        try {
            withContext(NonCancellable) {
                membership.remove(key)
                try {
                    repository.setCatalogSaved(owner, kind, id, saved)
                    membership[key] = saved
                } finally {
                    // A subscription shifts upstream offsets. An interrupted response can also
                    // have reached the server; re-read its state before offering another edit.
                    pages[kind] = newPage(kind)
                }
            }
        } finally {
            editing.remove(key)
        }
    }
}

// Published snapshots stay immutable for playback queues. Only check IDs in
// the incoming batch and share the existing list storage when appending.
internal expect fun createPageIndex(): PageIndex

internal interface PageIndex {
    fun accept(ids: List<ULong>): List<UInt>
}

internal class DistinctRows<T>(private val id: (T) -> ULong) {
    private val rows = mutableStateListOf<T>()
    private val seen = createPageIndex()
    val items: List<T> get() = rows.toList()

    fun append(batch: List<T>): Boolean = rows.addAll(seen.accept(batch.map(id)).map { batch[it.toInt()] })
}

internal class CatalogPage<T>(
    id: (T) -> ULong,
    private val fetch: suspend (Int, Int) -> CatalogSlice<T>,
) {
    private val rows = DistinctRows(id)
    val items get() = rows.items
    var complete by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var offset by mutableIntStateOf(0)
        private set
    var total by mutableStateOf<Int?>(null)
        private set

    suspend fun loadMore() {
        if (loading || complete) return
        loading = true
        failed = false
        try {
            val limit = 24
            request({ fetch(offset, limit) }, { page ->
                val added = rows.append(page.items)
                // Some upstream searches repeat the final page even as the raw offset advances.
                complete = !page.more || !added
                offset += page.items.size
                total = page.total ?: total
            }, { failed = true })
        } finally {
            loading = false
        }
    }
}

package studio.iey.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import studio.iey.data.CatalogDetail
import studio.iey.data.CatalogEntry
import studio.iey.data.IeyRepository

internal class ArtistBrowse(val id: ULong, private val repository: IeyRepository) {
    var detail by mutableStateOf<CatalogDetail?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var showReleases by mutableStateOf(false)
    val list = LazyListState()
    val releases = catalogList(CatalogEntry::id) { offset, limit -> repository.artistAlbums(id, offset, limit) }

    suspend fun load() {
        if (detail != null) return
        failed = false
        request({ repository.artistTopSongs(id) }, { detail = it }, { failed = true })
    }
}

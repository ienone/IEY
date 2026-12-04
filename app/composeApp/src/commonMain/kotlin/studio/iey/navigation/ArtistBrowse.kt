package studio.iey.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import studio.iey.data.CatalogDetail
import studio.iey.data.CatalogEntry
import studio.iey.data.IeyRepository

internal class ArtistBrowse(
    val id: ULong,
    repository: IeyRepository,
    initial: CatalogDetail?,
    private val fetch: suspend (ULong) -> CatalogDetail,
) {
    var detail by mutableStateOf(initial)
        private set
    var failed by mutableStateOf(false)
        private set
    var showReleases by mutableStateOf(false)
    val list = LazyListState()
    val releases = catalogList(CatalogEntry::id) { offset, limit -> repository.artistAlbums(id, offset, limit) }

    suspend fun load() {
        if (detail != null) return
        failed = false
        request({ fetch(id) }, { detail = it }, { failed = true })
    }
}

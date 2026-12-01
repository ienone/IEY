package studio.iey.navigation

import androidx.compose.runtime.*
import studio.iey.data.IeyRepository
import studio.iey.data.TrackSummary

internal class SongSearch(val query: String) {
    var tracks by mutableStateOf(emptyList<TrackSummary>())
        private set
    var complete by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    private var offset = 0

    suspend fun loadMore(repository: IeyRepository) {
        if (loading || complete || query.isBlank()) return
        loading = true
        failed = false
        try {
            val limit = 24
            request({ repository.searchTracks(query, offset, limit) }, { page ->
                tracks = (tracks + page).distinctBy { it.id }
                offset += page.size
                complete = page.size < limit
            }, { failed = true })
        } finally {
            loading = false
        }
    }
}

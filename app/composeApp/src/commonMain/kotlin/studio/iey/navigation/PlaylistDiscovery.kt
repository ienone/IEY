package studio.iey.navigation

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import studio.iey.data.*

internal class PlaylistDiscovery(private val repository: IeyRepository) {
    var tags by mutableStateOf<List<PlaylistTag>?>(null)
        private set
    var tagsFailed by mutableStateOf(false)
        private set
    var category by mutableStateOf("全部")
        private set
    var featured by mutableStateOf(false)
        private set
    var results by mutableStateOf(page(category, featured))
        private set
    var scroll by mutableStateOf(LazyGridState())
        private set

    suspend fun loadTags() {
        if (tags != null) return
        tagsFailed = false
        request(repository::playlistCategories, { tags = it.distinctBy(PlaylistTag::name) }, { tagsFailed = true })
    }

    fun filter(category: String = this.category, featured: Boolean = this.featured) {
        val selected = if (featured && tags.orEmpty().none { it.featured && it.name == category }) "全部" else category
        if (selected == this.category && featured == this.featured) return
        this.category = selected
        this.featured = featured
        results = page(selected, featured)
        scroll = LazyGridState()
    }

    private fun page(category: String, featured: Boolean): CatalogPage<PlaylistSummary> {
        var before = 0uL
        return CatalogPage(PlaylistSummary::id) { offset, limit ->
            val batch = repository.browsePlaylists(category, featured, offset, before, limit)
            batch.before?.let { before = it }
            CatalogSlice(batch.items, batch.more)
        }
    }
}

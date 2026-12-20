package studio.iey.navigation

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import studio.iey.data.*

internal class PlaylistCategories(private val repository: IeyRepository) {
    var tags by mutableStateOf<List<PlaylistTag>?>(null)
        private set
    var tagsFailed by mutableStateOf(false)
        private set

    suspend fun loadTags() {
        if (tags != null) return
        tagsFailed = false
        request(repository::playlistCategories, { tags = it.distinctBy(PlaylistTag::name) }, { tagsFailed = true })
    }
}

internal class PlaylistDiscovery(private val repository: IeyRepository, private val categories: PlaylistCategories) {
    val tags get() = categories.tags
    val tagsFailed get() = categories.tagsFailed
    suspend fun loadTags() = categories.loadTags()

    var recommended by mutableStateOf(true)
    var category by mutableStateOf("全部")
        private set
    var featured by mutableStateOf(false)
        private set
    var results by mutableStateOf(page(category, featured))
        private set
    var scroll by mutableStateOf(LazyGridState())
        private set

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

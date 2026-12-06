package studio.iey.navigation

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.*
import studio.iey.data.TrackSummary
import studio.iey.data.CatalogDetail
import studio.iey.data.CatalogEntry
import studio.iey.data.IeyRepository

internal enum class ArtistSection(val title: String, val tag: String) {
    Popular("热门歌曲", "artist-songs-tab"), All("全部歌曲", "artist-all-tab"), Albums("专辑", "artist-releases-tab"),
}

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
    var pager by mutableStateOf(AnchoredDraggableState(ArtistSection.Popular))
        private set

    fun show(section: ArtistSection) {
        pager = AnchoredDraggableState(section)
    }

    fun position(width: Int): Float =
        if (pager.offset.isNaN() || width == 0) pager.currentValue.ordinal.toFloat()
        else (-pager.offset / width).coerceIn(0f, ArtistSection.entries.lastIndex.toFloat())

    // The artist header has one vertical position. Each catalogue keeps its own list position.
    val header = TopAppBarState(-Float.MAX_VALUE, 0f, 0f)

    suspend fun returnToTop(section: ArtistSection) {
        lists.getValue(section).animateScrollToItem(0)
        androidx.compose.animation.core.animate(header.heightOffset, 0f) { value, _ -> header.heightOffset = value }
    }

    val lists = ArtistSection.entries.associateWith { LazyListState() }
    val songs = catalogList(TrackSummary::id) { offset, limit -> repository.artistSongs(id, offset, limit) }

    suspend fun select(section: ArtistSection, reduced: Boolean) {
        if (reduced) pager.snapTo(section) else pager.animateTo(section, tween(260))
    }

    val releases = catalogList(CatalogEntry::id) { offset, limit -> repository.artistAlbums(id, offset, limit) }

    suspend fun load() {
        if (detail != null) return
        failed = false
        request({ fetch(id) }, { detail = it }, { failed = true })
    }
}

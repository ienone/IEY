package studio.iey.navigation

import androidx.compose.runtime.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import studio.iey.data.*

internal class RecentDetails<T : Any>(private val limit: Int) {
    private val entries = linkedMapOf<ULong, Pair<kotlin.time.TimeMark, T>>()

    operator fun get(id: ULong): T? {
        val entry = entries.remove(id) ?: return null
        if (entry.first.elapsedNow().inWholeMinutes >= 5) return null
        entries[id] = entry
        return entry.second
    }

    fun put(id: ULong, value: T) {
        entries.remove(id)
        entries[id] = kotlin.time.TimeSource.Monotonic.markNow() to value
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    fun remove(id: ULong) { entries.remove(id) }
    fun clear() = entries.clear()
}

internal class CatalogCache(private val repository: IeyRepository) {
    fun playlist(id: ULong) = firstPages[id]
    fun album(id: ULong) = albums[id]
    fun artist(id: ULong) = artists[id]
    fun forgetPlaylist(id: ULong) = firstPages.remove(id)

    // Keep metadata only. A revisit starts with the first page, never a retained
    // composition, decoded cover, or the entire paginated track list.
    private val previews = mutableStateMapOf<ULong, PlaylistDetail>()
    private val previewOrder = mutableListOf<ULong>()
    private val firstPages = RecentDetails<PlaylistDetail>(8)

    private val albums = RecentDetails<CatalogDetail>(6)

    fun homePreview(id: ULong?) = id?.let { previews[it] }

    fun cacheAlbum(id: ULong, detail: CatalogDetail, revision: Int) {
        if (revision == previewRevision && detail.tracks.size <= 100) albums.put(id, detail)
    }

    fun cachePlaylist(page: PlaylistDetail, revision: Int) {
        if (revision != previewRevision || page.offset != 0 || page.tracks.size > PageVisit.Playlist.PageSize ||
            (page.trackIds?.size ?: 0) > 10_000) return
        firstPages.put(page.summary.id, page)
    }

    var previewRevision by mutableIntStateOf(0)
        private set

    fun invalidate() {
        previews.clear()
        previewOrder.clear()
        firstPages.clear()
        albums.clear()
        previewRevision++
    }

    suspend fun loadHomePreview(id: ULong, failure: () -> Unit) {
        previewOrder.remove(id)
        if (id in previews) {
            previewOrder.add(id)
            return
        }
        val revision = previewRevision
        val context = currentCoroutineContext()
        val cached = firstPages[id]?.takeIf { it.tracks.size >= minOf(5, it.totalTracks) }
        request(
            { cached ?: repository.playlistDetail(id, 0, 5) },
            {
                context.ensureActive()
                if (revision == previewRevision) {
                    previewOrder.remove(id)
                    previewOrder.add(id)
                    // Keep large ID lists only in the bounded detail cache. Opening a
                    // preview or starting its queue can continue from that same order.
                    if (cached == null) cachePlaylist(it, revision)
                    previews[id] = it.copy(tracks = it.tracks.take(5), trackIds = null)
                    if (previewOrder.size > 12) previews.remove(previewOrder.removeAt(0))
                }
            },
            { if (revision == previewRevision) failure() },
        )
    }

    // Search previews and player credits already fetch the full artist response.
    private val artists = linkedMapOf<ULong, CatalogDetail>()
    suspend fun artistDetail(id: ULong): CatalogDetail {
        artists[id]?.let { return it }
        val detail = repository.artistTopSongs(id)
        if (artists.size >= 6) artists.remove(artists.keys.first())
        artists[id] = detail
        return detail
    }

    suspend fun artistPortrait(id: ULong): String? = optional {
        artistDetail(id).let { it.portraitUrl ?: it.entry.coverUrl }
    }
}

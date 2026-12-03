package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.CatalogPage
import studio.iey.navigation.SavedCatalogLibrary

class SavedCatalogTest {
    private val artist = CatalogEntry(71u, "Artist", null)

    @Test
    fun paginationKeepsPlaybackSnapshotsAndAdvancesByRawCount() = runBlocking {
        val offsets = mutableListOf<Int>()
        val page = CatalogPage<Int>({ it.toULong() }) { offset, _ ->
            offsets += offset
            CatalogSlice(if (offset == 0) listOf(1, 1, 2) else listOf(2, 3), more = true)
        }
        page.loadMore()
        val playing = page.items
        repeat(3) { page.loadMore() }
        assertEquals(listOf(1, 2), playing)
        assertEquals(listOf(1, 2, 3), page.items)
        assertEquals(listOf(0, 3, 5), offsets)
        assertTrue(page.complete)
    }

    @Test
    fun aCompletedEditInvalidatesEarlierPagesAndSurvivesLeavingTheScreen() = runBlocking {
        val oldRead = CompletableDeferred<Unit>()
        val write = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val releaseOldPage = CompletableDeferred<Unit>()
        var stored = false
        var writes = 0
        val repo = object : SavedCatalogRepository {
            override suspend fun savedCatalog(kind: SavedMedia, offset: Int, limit: Int): CatalogSlice<CatalogEntry> {
                val snapshot = if (stored) listOf(artist) else emptyList()
                oldRead.complete(Unit)
                releaseOldPage.await()
                return CatalogSlice(snapshot, false, snapshot.size)
            }
            override suspend fun catalogSaved(kind: SavedMedia, id: ULong) = stored
            override suspend fun setCatalogSaved(owner: ULong, kind: SavedMedia, id: ULong, saved: Boolean) {
                assertEquals(5uL, owner)
                assertEquals(artist.id, id)
                assertEquals(SavedMedia.Artists, kind)
                writes++
                write.complete(Unit)
                finishWrite.await()
                stored = saved
            }
        }
        val library = SavedCatalogLibrary(5u, repo)
        val kind = SavedMedia.Artists
        val stale = library.pages.getValue(kind)
        val read = launch { stale.loadMore() }
        oldRead.await()
        library.readMembership(kind, artist.id)
        assertEquals(false, library.isSaved(kind, artist.id))
        val edit = launch { library.setSaved(kind, artist.id, true) }
        write.await()
        assertTrue(library.isEditing(kind, artist.id))
        library.setSaved(kind, artist.id, true)
        edit.cancel()
        finishWrite.complete(Unit)
        edit.join()
        releaseOldPage.complete(Unit)
        read.join()
        assertTrue(stale.items.isEmpty())
        val refreshed = library.pages.getValue(kind)
        refreshed.loadMore()
        assertEquals(listOf(artist), refreshed.items)
        assertEquals(1, refreshed.total)
        assertEquals(1, writes)
        assertEquals(true, library.isSaved(kind, artist.id))
        library.setSaved(kind, artist.id, false)
        val removed = library.pages.getValue(kind)
        removed.loadMore()
        assertTrue(removed.complete && removed.items.isEmpty())
        assertEquals(0, removed.total)
        assertEquals(2, writes)
        assertEquals(false, library.isSaved(kind, artist.id))
    }

    @Test
    fun lostWriteResponseRequiresReadingBackTheRemoteState() = runBlocking {
        var stored = false
        val library = SavedCatalogLibrary(9u, object : SavedCatalogRepository {
            override suspend fun savedCatalog(kind: SavedMedia, offset: Int, limit: Int) =
                CatalogSlice(emptyList<CatalogEntry>(), false, 0)
            override suspend fun catalogSaved(kind: SavedMedia, id: ULong) = stored
            override suspend fun setCatalogSaved(owner: ULong, kind: SavedMedia, id: ULong, saved: Boolean) {
                stored = saved
                throw java.io.IOException("response interrupted")
            }
        })
        val kind = SavedMedia.Albums
        library.pages.getValue(kind).loadMore()
        assertFailsWith<java.io.IOException> { library.setSaved(kind, 17u, true) }
        assertNull(library.isSaved(kind, 17u))
        assertFalse(library.isEditing(kind, 17u))
        library.readMembership(kind, 17u)
        assertEquals(true, library.isSaved(kind, 17u))
    }
}

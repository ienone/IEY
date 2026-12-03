package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.*

class PlaylistEditingTest {
    @Test
    fun firstPageSurvivesReopeningButNotAnAccountChange() = runBlocking {
        val state = PlayerState()
        val id = LocalIeyRepository.personalizedPlaylists().first().id
        val page = LocalIeyRepository.playlistDetail(id, 0, 5)
        val revision = state.previewRevision
        state.cachePlaylist(page, revision)
        state.open("list/$id")
        assertEquals(page, (state.currentVisit as PageVisit.Playlist).detail)
        state.pop()
        state.signedIn("听众")
        state.cachePlaylist(page, revision)
        state.open("list/$id")
        assertNull((state.currentVisit as PageVisit.Playlist).detail)
    }

    @Test
    fun homePreviewIsReusedAndLateResultsCannotCrossRefresh() = runBlocking {
        var reads = 0
        val release = CompletableDeferred<Unit>()
        val api = object : IeyRepository by LocalIeyRepository {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
                assertEquals(5, limit)
                if (++reads == 1) release.await()
                return LocalIeyRepository.playlistDetail(id, offset, limit)
            }
        }
        val state = PlayerState(repository = api)
        val id = api.personalizedPlaylists().first().id
        val first = launch(start = CoroutineStart.UNDISPATCHED) { state.loadHomePreview(id) { fail() } }
        state.loadPlaylists()
        release.complete(Unit)
        first.join()
        assertNull(state.homePreview(id))
        repeat(2) { state.loadHomePreview(id) { fail() } }
        val other = api.personalizedPlaylists()[1].id
        state.loadHomePreview(other) { fail() }
        state.loadHomePreview(id) { fail() }
        assertEquals(3, reads)
        assertEquals(id, state.homePreview(id)?.summary?.id)
        state.signedIn("听众")
        assertNull(state.homePreview(id))
    }

    @Test
    fun selectionOnlyWritesToAnOwnedListAndRefreshesCachedVisits() = runBlocking {
        val own = PlaylistSummary(8u, "通勤", 3, libraryKind = PlaylistKind.Created)
        val other = own.copy(id = 12u, libraryKind = PlaylistKind.Saved)
        val liked = own.copy(id = 21u, isLikedPlaylist = true)
        val song = TrackSummary(39u, "曲目", listOf("歌手"), "专辑", 185000)
        val start = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var writes = 0
        val api = object : IeyRepository by LocalIeyRepository, PlaylistEditor {
            override suspend fun userPlaylists() = listOf(own, other, liked)
            override suspend fun listener() = Listener(7u, "听众", null)
            override suspend fun createPlaylist(owner: ULong, name: String, privateList: Boolean): PlaylistSummary = error("unexpected creation")
            override suspend fun addPlaylistSong(owner: ULong, playlist: ULong, song: ULong): PlaylistAddition {
                assertEquals(7uL, owner)
                assertEquals(own.id, playlist)
                assertEquals(39uL, song)
                writes++
                if (writes == 1) throw java.io.IOException("interrupted")
                start.complete(Unit)
                finish.await()
                return PlaylistAddition(writes > 2, 4)
            }
        }
        val s = PlayerState(repository = api)
        s.choosePlaylist(song)
        assertTrue(s.loginVisible)
        s.signedIn("听众")
        s.loadLibrary()
        s.openPlaylist(own)
        val first = s.currentVisit as PageVisit.Playlist
        s.selectTab(Tab.Library)
        s.openPlaylist(own)
        val second = s.currentVisit as PageVisit.Playlist
        s.choosePlaylist(song)
        val picker = checkNotNull(s.playlistDestination)
        assertEquals(listOf(own), s.editablePlaylists)
        s.addToPlaylist(picker, other)
        s.addToPlaylist(picker, liked)
        assertEquals(0, writes)
        s.addToPlaylist(picker, own)
        assertEquals(own.id, picker.failed)
        val edit = launch { s.addToPlaylist(picker, own) }
        start.await()
        s.addToPlaylist(picker, own)
        edit.cancel()
        finish.complete(Unit)
        edit.join()
        assertEquals(2, writes)
        assertNull(s.playlistDestination)
        assertEquals(4, s.editablePlaylists.single().trackCount)
        assertEquals(1, first.revision)
        assertEquals(1, second.revision)
        s.choosePlaylist(song)
        s.addToPlaylist(checkNotNull(s.playlistDestination), own)
        assertEquals(4, s.editablePlaylists.single().trackCount)
        assertEquals("这首歌已在《通勤》", s.notice?.message)
    }

    @Test
    fun creationRecoversALostResponseAndRetriesOnlyTheUnfinishedSongAddition() = runBlocking {
        val existing = PlaylistSummary(6u, "雨天", 12, libraryKind = PlaylistKind.Created)
        val created = existing.copy(id = 42u, trackCount = 0)
        var creations = 0
        var additions = 0
        var failRead = false
        val api = object : IeyRepository by LocalIeyRepository, PlaylistEditor {
            override suspend fun listener() = Listener(7u, "听众", null)
            override suspend fun userPlaylists(): List<PlaylistSummary> {
                if (failRead) { failRead = false; throw java.io.IOException("offline") }
                return if (creations == 0) listOf(existing) else listOf(created, existing)
            }
            override suspend fun createPlaylist(owner: ULong, name: String, privateList: Boolean): PlaylistSummary {
                assertEquals(7uL, owner)
                assertEquals("雨天", name)
                assertTrue(privateList)
                creations++
                failRead = true
                throw java.io.IOException("response lost")
            }
            override suspend fun addPlaylistSong(owner: ULong, playlist: ULong, song: ULong): PlaylistAddition {
                assertEquals(42uL, playlist)
                if (++additions == 1) throw java.io.IOException("unavailable")
                return PlaylistAddition(false, 1)
            }
        }
        val s = PlayerState(repository = api)
        s.signedIn("听众")
        s.loadLibrary()
        val song = TrackSummary(39u, "曲目", listOf("歌手"), "专辑", 185000)
        s.choosePlaylist(song)
        val destination = checkNotNull(s.playlistDestination)
        s.startPlaylist(destination)
        val draft = checkNotNull(s.playlistDraft)
        s.createPlaylist(draft)
        assertEquals(0, creations)
        draft.name = "  雨天 "
        s.createPlaylist(draft)
        assertNotNull(draft.error)
        assertEquals(1, creations)
        s.createPlaylist(draft)
        assertNull(s.playlistDraft)
        assertEquals(1, creations)
        assertEquals(listOf(created, existing), s.editablePlaylists)
        assertEquals(created.id, destination.failed)
        s.addToPlaylist(destination, created)
        assertNull(s.playlistDestination)
        assertEquals(2, additions)
        assertEquals(1L, s.editablePlaylists.first().trackCount)
        assertEquals(12L, s.editablePlaylists.last().trackCount)
    }
}

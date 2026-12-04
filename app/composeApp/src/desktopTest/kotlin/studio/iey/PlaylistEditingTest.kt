package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.*

class PlaylistEditingTest {
    @Test
    fun previewAndQueueShareOnePlaylistOrder() = runBlocking {
        val id = LocalIeyRepository.personalizedPlaylists().first().id
        val template = LocalIeyRepository.playlistDetail(id, 0, 1)
        val songs = List(12) { template.tracks.first().copy(id = (it + 1).toULong()) }
        val ids = songs.map { it.id }
        var batches = 0
        var reads = 0
        val api = object : IeyRepository by LocalIeyRepository, PlaylistSongReader {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail {
                reads++
                assertEquals(0, offset)
                assertEquals(5, limit)
                return template.copy(totalTracks = songs.size, tracks = songs.take(limit), trackIds = ids)
            }

            override suspend fun playlistSongs(ids: List<ULong>): List<TrackSummary> {
                batches++
                assertEquals(songs.drop(5).map { it.id }, ids)
                return songs.drop(5)
            }
        }
        val state = PlayerState(repository = api)
        state.loadHomePreview(id) { fail() }
        val preview = assertNotNull(state.homePreview(id))
        assertNull(preview.trackIds)
        state.play(songs.first(), preview.tracks, "playlist/$id")
        state.completePreviewQueue(id)
        assertEquals(songs, state.upcoming)
        state.open("list/$id")
        val detail = assertNotNull((state.currentVisit as PageVisit.Playlist).detail)
        assertEquals(ids, detail.trackIds)
        state.changePlaybackMode(PlaybackMode.Shuffle)
        assertEquals(songs.subList(5, 9), state.playlistPage(id, detail, 5, 4).tracks)
        assertEquals(songs.drop(9), state.playlistPage(id, detail, 9, Int.MAX_VALUE).tracks)
        assertEquals(1, reads)
        assertEquals(1, batches)
        // A new catalog snapshot can contain updated metadata for the same IDs.
        state.playlistPage(id, detail.copy(summary = detail.summary.copy()), 5, 7)
        assertEquals(2, batches)
        state.changePlaybackMode(PlaybackMode.InOrder)
        state.removeQueuedSong(4)
        assertEquals(songs.drop(5), state.playlistPage(id, detail, 5, 7).tracks)
        assertEquals(3, batches)
    }

    @Test
    fun changingListenerDropsOldResultsButKeepsPlaybackAndIgnoresLateLikes() = runBlocking {
        val song = LocalIeyRepository.dailySongs().first()
        val release = CompletableDeferred<Unit>()
        var reads = 0
        val api = object : IeyRepository by LocalIeyRepository {
            override suspend fun likedSongs(): LikedSongs {
                if (++reads > 1) release.await()
                return LikedSongs(setOf(song.id), listOf(song))
            }
        }
        val state = PlayerState(repository = api)
        state.signedIn("甲")
        state.loadDaily()
        state.loadPlaylists()
        state.loadLibrary()
        state.play(song, state.daily, "daily")
        assertTrue(state.isLiked(song.id) && state.playlists.isNotEmpty())
        val queue = state.upcoming
        val pending = launch(start = CoroutineStart.UNDISPATCHED) { state.libraryRequests.getValue(Feed.Likes)() }
        state.signedIn("乙")
        release.complete(Unit)
        pending.join()
        assertFalse(state.isLiked(song.id))
        assertTrue(state.favorites.isEmpty() && state.daily.isEmpty() && state.playlists.isEmpty())
        assertEquals("正在加载", state.feedStatus[Feed.Likes])
        assertEquals(song.id, state.track?.id)
        assertEquals(queue, state.upcoming)
        assertTrue(state.playing)
    }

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

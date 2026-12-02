package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.*

class PlaylistEditingTest {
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
}

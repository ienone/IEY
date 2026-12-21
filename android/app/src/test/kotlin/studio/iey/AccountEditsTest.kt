package studio.iey

import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import studio.iey.data.*
import studio.iey.navigation.PageVisit
import studio.iey.navigation.PlayerState

class AccountEditsTest {
    private val listener = Listener(7u, "听众", null)
    private val song = TrackSummary(12u, "歌", listOf("歌手"), "专辑", 120_000)
    private val playlist = PlaylistSummary(35u, "收藏", 2)

    private class Library : IeyRepository by LocalIeyRepository, QrLoginRepository {
        val writes = mutableListOf<Pair<String, ULong>>()
        var likeReply: CompletableDeferred<Unit>? = null

        override suspend fun startQrLogin(): LoginQrCode = error("unexpected QR login")
        override suspend fun pollQrLogin(): LoginStatus = error("unexpected QR poll")

        override suspend fun setLiked(owner: ULong, id: ULong, liked: Boolean) {
            writes += "like" to owner
            likeReply?.await()
        }

        override suspend fun setPlaylistSaved(owner: ULong, id: ULong, saved: Boolean) {
            writes += "playlist" to owner
        }

        override suspend fun discardFmTrack(owner: ULong, id: ULong, listenedSeconds: UInt) {
            writes += "fm" to owner
        }
    }

    @Test
    fun restoredAccountCanEditBeforeAnyLibraryPageLoads() = runBlocking {
        val library = Library()
        val state = PlayerState(repository = library)
        AccountRestoration(state, false, { listener }, {}, { error("unexpected unlock") }).run()
        assertEquals(listener, state.account)
        assertEquals(listener.nickname, state.nickname)
        state.favorite(song)
        state.savePlaylist(playlist, true)
        state.prepareFm()
        state.advanceFm(discard = true)
        assertEquals(listOf("like", "playlist", "fm").map { it to listener.id }, library.writes)
        assertTrue(state.isLiked(song.id))
        assertTrue(state.isPlaylistSaved(playlist))
    }

    @Test
    fun oldReplyAndQueuedLikeCannotChangeAnotherLibrary() = runBlocking {
        val pending = CompletableDeferred<Unit>()
        val library = Library().apply { likeReply = pending }
        val state = PlayerState(repository = library)
        state.completeLogin(LoginStatus.Authorized(listener))
        val first = launch(start = CoroutineStart.UNDISPATCHED) { state.favorite(song) }
        val queued = launch(start = CoroutineStart.UNDISPATCHED) { state.favorite(song) }
        val next = listener.copy(id = 8u)
        state.completeLogin(LoginStatus.Authorized(next))
        pending.complete(Unit)
        first.join()
        queued.join()
        assertEquals(listOf("like" to listener.id), library.writes)
        assertFalse(state.isLiked(song.id))
        state.favorite(song)
        assertEquals("like" to next.id, library.writes.last())
        assertTrue(state.isLiked(song.id))
    }

    @Test
    fun guestRecommendationsAndPersonalPagesUseTheRightSource() {
        val state = PlayerState(repository = Library())
        assertEquals("daily", state.newSongsRoute)
        assertEquals("推荐新歌" to "daily", state.playbackOrigin())
        state.completeLogin(LoginStatus.Authorized(listener))
        assertEquals("new", state.newSongsRoute)
        assertEquals("每日推荐", state.recommendationTitle)

        state.openPerson(Correspondent(listener.id, listener.nickname))
        assertIs<PageVisit.Profile>(state.currentVisit)
        state.openPerson(Correspondent(88u, "听友"))
        assertEquals(88uL, assertIs<PageVisit.Person>(state.currentVisit).user)
    }

    @Test
    fun aGuestMustSignInWhileTheOfflineLibraryCanStillEditLocally() = runBlocking {
        val library = Library()
        val guest = PlayerState(repository = library)
        guest.favorite(song)
        assertTrue(guest.loginVisible)
        assertFalse(guest.isLiked(song.id))
        guest.dismissLogin()
        guest.savePlaylist(playlist, true)
        assertTrue(guest.loginVisible)
        assertFalse(guest.isPlaylistSaved(playlist))
        assertTrue(library.writes.isEmpty())

        val offline = PlayerState()
        offline.favorite(song)
        offline.savePlaylist(playlist, true)
        assertTrue(offline.isLiked(song.id))
        assertTrue(offline.isPlaylistSaved(playlist))
    }
}

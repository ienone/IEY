package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.datetime.LocalDate
import studio.iey.data.*
import studio.iey.navigation.PlayerState

class RepositoryContractTest {
    @Test
    fun laterPagesUseTheOriginalOrderAndSkipRedundantPlaylistReads() = runBlocking {
        val songs = LocalIeyRepository.dailySongs()
        val calls = mutableListOf<List<ULong>>()
        val repo = object : IeyRepository by LocalIeyRepository, PlaylistSongReader {
            override suspend fun playlistDetail(id: ULong, offset: Int, limit: Int): PlaylistDetail =
                error("unexpected playlist reload")
            override suspend fun playlistSongs(ids: List<ULong>): List<TrackSummary> {
                calls += ids
                return ids.map { id -> songs.first { it.id == id } }
            }
        }
        val ids = listOf(songs[0].id, songs[2].id, songs[1].id, songs[2].id)
        val first = PlaylistDetail(PlaylistSummary(42u, "test", 4), null, 4, 0, songs.take(1), trackIds = ids)
        val tail = repo.playlistPage(42u, first, 1, Int.MAX_VALUE)
        assertEquals(ids.drop(1), tail.tracks.map { it.id })
        assertTrue(repo.playlistPage(42u, first, 4, 10).tracks.isEmpty())
        assertEquals(listOf(ids.drop(1)), calls)
    }

    @Test
    fun catalogPagesPreserveMembershipAndSearchBothKinds() = runBlocking {
        val repository: IeyRepository = LocalIeyRepository
        val daily = repository.dailySongs()
        val lists = repository.personalizedPlaylists()
        assertTrue(daily.size >= 16 && lists.size >= 12)
        assertEquals(daily.size, daily.distinctBy { it.id }.size)
        assertEquals(lists.size, lists.distinctBy { it.id }.size)
        assertEquals(lists.take(3), repository.personalizedPlaylists(3))
        for (list in lists) {
            val full = repository.playlistDetail(list.id)
            assertEquals(list, full.summary)
            assertEquals(list.trackCount.toInt(), full.totalTracks)
            val pages =
                (0 until full.totalTracks step 3).flatMap { offset ->
                    val page = repository.playlistDetail(list.id, offset, 3)
                    assertEquals(offset, page.offset)
                    page.tracks
                }
            assertEquals(full.tracks, pages)
            assertTrue(pages.all { it in daily })
            assertTrue(repository.playlistDetail(list.id, full.totalTracks + 1).tracks.isEmpty())
        }
        val recordings = repository.search("cHrIs").tracks
        val artist = repository.searchArtists("cHrIs").single()
        val artistPage = repository.artistTopSongs(artist.id)
        assertEquals(recordings, artistPage.tracks)
        assertTrue(artistPage.tracks.all { track -> track.artistRefs.any { it.id == artist.id } })
        val releases = repository.artistAlbums(artist.id)
        assertEquals(releases.drop(2).take(2), repository.artistAlbums(artist.id, 2, 2))
        val album = repository.searchAlbums(releases.first().name).first()
        assertEquals(releases.first(), album)
        assertTrue(repository.albumDetail(album.id).tracks.all { it.albumId == album.id })
        assertEquals(6, recordings.size)
        assertTrue(recordings.all { it.coverUrl?.startsWith("https://") == true })
        assertEquals(recordings.drop(2).take(2), repository.search("Chris", 2, 2).tracks)
        assertEquals(lists.first(), repository.search(lists.first().name).playlists.single())
        assertTrue(repository.lyrics(recordings.first().id).lines.isEmpty())
        val lines = repository.lyrics(daily.first().id).lines
        assertTrue(
            lines.size >= 2 &&
                lines.zipWithNext().all { (first, next) -> first.startMs < next.startMs }
        )
        assertEquals(
            Quality.Hires,
            repository.streamInfo(daily.first().id, Quality.Hires).actualQuality,
        )
    }

    @Test
    fun deviceWeekSurvivesReopeningAndIgnoresSeeking() = runBlocking {
        val values = mutableMapOf<LocalDate, Long>()
        val store =
            object : ListeningTimeStore {
                override fun seconds(day: LocalDate) = values[day] ?: 0L

                override fun save(day: LocalDate, seconds: Long) {
                    values[day] = seconds
                }
            }
        val player = PlayerState(listeningTime = store)
        player.loadDaily()
        repeat(3) { player.countSecond() }
        player.seek(90)
        val reopened = PlayerState(listeningTime = store)
        assertEquals(3L, reopened.stats.totalSeconds)
        assertEquals(3L, reopened.stats.secondsByDay[reopened.date.dayOfWeek.ordinal])
    }

    @Test
    fun injectedRepositoryCanChangeTrackWhileItsPreviousResponseIsInFlight() = runBlocking {
        val first = TrackSummary(ULong.MAX_VALUE, "First", listOf("Artist"), "Album", 11000)
        val next = first.copy(id = first.id - 1u, name = "Next")
        val gate = CompletableDeferred<Unit>()
        val injected =
            object : IeyRepository by LocalIeyRepository {
                override suspend fun dailySongs() = listOf(first, next)

                override suspend fun streamInfo(id: ULong, quality: Quality): StreamResolution {
                    if (id == first.id) gate.await()
                    return StreamResolution(
                        id,
                        null,
                        null,
                        null,
                        null,
                        if (id == first.id) Availability.Playable else Availability.Expired,
                    )
                }

                override suspend fun lyrics(id: ULong): LyricDocument {
                    if (id == first.id) gate.await()
                    return LyricDocument(
                        listOf(LyricLine(0, null, id.toString(), emptyList(), null))
                    )
                }
            }
        val state = PlayerState(repository = injected)
        state.loadDaily()
        assertEquals(0, state.seconds)
        val oldStream = launch(start = CoroutineStart.UNDISPATCHED) { state.loadStream(first.id) }
        val oldLyrics = launch(start = CoroutineStart.UNDISPATCHED) { state.loadLyrics(first.id) }
        state.skip(1)
        state.loadStream(next.id)
        state.loadLyrics(next.id)
        gate.complete(Unit)
        joinAll(oldStream, oldLyrics)
        assertEquals(next.id, state.stream?.songId)
        assertEquals(next.id.toString(), state.verses?.lines?.single()?.text)
        state.togglePlayback()
        assertFalse(state.playing)
        state.favorite()
        assertEquals(listOf(next), state.favorites.toList())
    }
}

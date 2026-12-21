package studio.iey

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import studio.iey.data.*
import studio.iey.feature.*
import studio.iey.navigation.*

class PlayerFlowTest {
    @Test
    fun sharedSongsKeepArtworkAndLinks() {
        val card = studio.iey.bindings.Message(
            sender = null, text = "晚安", time = 120, unread = 0,
            link = "https://music.163.com/song?id=13", messageId = null,
            shared = studio.iey.bindings.Attachment("月光", "甲 / 乙", "https://p2.music.126.net/b.jpg"),
        ).toLetter()
        assertEquals("晚安", card.text)
        assertEquals("月光", card.shared?.title)
        assertEquals("甲 / 乙", card.shared?.caption)
        assertEquals("https://p2.music.126.net/b.jpg", card.shared?.image)
        assertEquals("shared-song/13", sharedMusic(card.link!!)!!.route)
    }

    @Test
    fun songDetailsRoundTripSurvivesNestedNavigation() = runBlocking<Unit> {
        val s = PlayerState(repository = LocalIeyRepository)
        val songs = LocalIeyRepository.dailySongs()
        s.play(songs.first(), songs)
        s.openPlayer()
        s.phonePage = 2
        val origin = s.currentVisit
        s.openFromListening("list/42", false, scrollIndex = 8, scrollOffset = 12)
        val visit = s.currentVisit
        assertTrue(visit.listeningReturn?.fromDetails == true)
        assertEquals(8, visit.listeningReturn?.scrollIndex)
        s.phonePage = 0
        s.open("album/21")
        s.pop()
        assertSame(visit, s.currentVisit)
        assertEquals(0f, s.expansionTarget)
        s.pop()
        assertSame(origin, s.currentVisit)
        assertEquals(1f, s.expansionTarget)
        assertEquals(2, s.phonePage)
        s.expansionTarget = 0f
        s.phonePage = 0
        s.open("list/42")
        s.pop()
        assertEquals(0f, s.expansionTarget)
    }

    @Test
    fun songTotalsSurviveRecentListEvictionUntilCleared() = runBlocking {
        val track = LocalIeyRepository.dailySongs().first()
        val history = ListeningHistory(null)
        history.record(track, 1000, 1)
        history.credit(track.id, 13)
        history.record(track, 3000, 1)
        repeat(100) { history.record(track.copy(id = track.id + it.toULong() + 1u), 4000L + it) }
        assertTrue(history.value.plays.none { it.track.id == track.id })
        history.record(track, 4500, 2)
        history.enable(false)
        history.credit(track.id, 100)
        history.record(track, 5000, 3)
        assertEquals(SongStats(1000, 2, 13), history.value.stats(track.id))
        history.clear()
        assertEquals(LocalPlayHistory(enabled = false), history.value)
    }
}

package studio.iey

import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import studio.iey.data.*
import studio.iey.navigation.*

class RoomSyncTest {
    @Test
    fun roomHeartbeatOnlySpeedsUpAtTrackBoundaries() {
        val clock = TestTimeSource()
        val timing = RoomHeartbeat()
        timing.update(clock.markNow() + 70000.milliseconds, newEntry = true)
        assertEquals(30000L, timing.nextDelay(30000, false))
        clock += 69400.milliseconds
        assertEquals(600L, timing.nextDelay(30000, false))
        clock += 600.milliseconds
        assertEquals(250L, timing.nextDelay(30000, false))
        assertTrue(timing.checkingBoundary)
        timing.update(null, newEntry = false)
        assertEquals(400L, timing.nextDelay(30000, true))
        repeat(10) { timing.nextDelay(30000, true) }
        assertEquals(30000L, timing.nextDelay(30000, true))
        timing.update(null, newEntry = true)
        assertFalse(timing.checkingBoundary)
        assertEquals(30000L, timing.nextDelay(30000, false))
        assertEquals(250L, timing.nextDelay(30000, true))
    }

    private val me = Listener(1u, "我", null)
    private val host = Correspondent(2u, "房主")
    private val guest = Correspondent(3u, "听友")
    private val preview = MultiRoom("r", null, listOf(host), 2, null, 0, null, true)

    @Test
    fun memberPreviewIncludesTheSignedInListenerButNotStaleParticipants() {
        val two = preview.participants(me, listOf(host, guest))
        assertEquals(listOf(2uL, 1uL), two.map { it.id })
        val three = preview.copy(count = 3)
        assertEquals(2, three.participants(me, listOf(host)).size)
        assertEquals(3, three.participants(me, listOf(host, guest, guest)).size)
        assertEquals(3, preview.copy(reportedCount = false).participants(me, listOf(host, guest)).size)
    }

    @Test
    fun onlyStableDecoderDelayIsAppliedOnANewRoomSeek() {
        val clock = TestTimeSource()
        val timing = RoomSeekTiming()
        val request = RequestedAudioController.Request(RequestedAudioController.Selection(8u), true,
            12_000L, roomStart = clock.markNow())
        assertEquals(0L, timing.begin(request, 80_000L))
        timing.observe(request, 12_000L)
        for (delay in listOf(391L, 323L, 285L, 336L, 315L)) {
            clock += 250.milliseconds
            timing.observe(request, checkNotNull(request.targetMs()) - delay)
        }
        assertEquals(0L, timing.begin(request.copy(play = false), 60_000L))
        assertEquals(0L, timing.begin(request.copy(roomStart = null), 60_000L))
        assertEquals(0L, timing.begin(request, 400L))
        assertEquals(285L, timing.begin(request, 60_000L))
        repeat(6) {
            clock += 200.milliseconds
            timing.observe(request, checkNotNull(request.targetMs()) + 285 - 310)
        }
        assertEquals(310L, timing.begin(request, 60_000L))
        repeat(6) { timing.observe(request, 0L) }
        assertEquals(0L, timing.begin(request, 60_000L))
    }

    @Test
    fun decoderStartupIsAddedOnceToARunningRoomSeek() {
        val clock = TestTimeSource()
        val audio = object : RequestedAudioController() {
            override fun setVolume(volume: Float) = Unit
            override suspend fun synchronize(player: PlayerState) = Unit
        }
        audio.followRoom(8u, 2200L, playing = true)
        val first = assertNotNull(audio.requests.value).copy(roomStart = clock.markNow())
        clock += 625.milliseconds
        assertEquals(2825L, first.targetMs())
        assertEquals(2200L, first.seekMs)
        audio.followRoom(8u, 3100L, playing = false)
        val paused = assertNotNull(audio.requests.value)
        assertSame(first.selection, paused.selection)
        assertEquals(first.seekVersion + 1L, paused.seekVersion)
        assertEquals(3100L, paused.targetMs())
        audio.followRoom(8u, 3100L, playing = true)
        assertSame(first.selection, audio.requests.value?.selection)
        audio.seek(8u, 400L)
        assertNull(audio.requests.value?.roomStart)
        assertEquals(400L, audio.requests.value?.targetMs())
        audio.followRoom(9u, 0L, playing = true)
        assertNotSame(first.selection, audio.requests.value?.selection)
        audio.pause()
        assertNull(audio.requests.value?.roomStart)
    }
}

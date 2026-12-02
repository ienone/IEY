package studio.iey

import kotlinx.coroutines.*
import studio.iey.data.*
import studio.iey.navigation.*
import kotlin.test.*
import kotlin.time.Clock

class TogetherSessionTest {
    private class Rooms(private val songs: List<TrackSummary>) : TogetherRepository {
        var members = mutableSetOf<ULong>()
        var order = emptyList<ULong>()
        var command: RoomPlayback? = null
        var reports = 0
        override suspend fun room(owner: ULong) = if (owner in members) ListeningRoom("shared", members.map { "听众$it" }) else null
        override suspend fun createRoom(owner: ULong): ListeningRoom { members.add(owner); return checkNotNull(room(owner)) }
        override suspend fun joinRoom(owner: ULong, room: String, inviter: ULong) = createRoom(owner)
        override suspend fun leaveRoom(owner: ULong, room: String) { members.remove(owner) }
        override suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>) =
            RoomSnapshot(command, this.order.takeUnless { it == order }.orEmpty())
        override suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong) { this.order = order }
        override suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long) {}
        override suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong) {
            reports++
            val clock = Clock.System.now().toEpochMilliseconds().toULong()
            this.command = RoomPlayback(command.song, owner, command.playing, command.position,
                maxOf(clock, (this.command?.sequence ?: 0u) + 1u))
        }
        override suspend fun roomTracks(owner: ULong, ids: List<ULong>) = ids.map { id -> songs.first { it.id == id } }
    }

    @Test fun twoListenersCanSwitchAndSeekWithoutEcho() = runBlocking<Unit> {
        val songs = LocalIeyRepository.dailySongs().take(3)
        val shared = Rooms(songs)
        suspend fun listener(id: ULong): PlayerState {
            val repo = object : IeyRepository by LocalIeyRepository, TogetherRepository by shared {
                override suspend fun listener() = Listener(id, "听众$id", null)
            }
            return PlayerState(repository = repo).also { it.loadLibrary() }
        }
        val host = listener(1u)
        val guest = listener(2u)
        val a = checkNotNull(host.together)
        val b = checkNotNull(guest.together)
        host.play(songs[0], songs)
        a.enter(null)
        val sending = launch { a.follow() }
        suspend fun until(condition: () -> Boolean) = withTimeout(7000) { while (!condition()) delay(20) }
        try {
            until { shared.command?.song == songs[0].id }
            b.enter(RoomInvitation("shared", 1u))
            val receiving = launch { b.follow() }
            try {
                until { guest.track?.id == songs[0].id && guest.upcoming == songs }
                guest.play(songs[1], guest.upcoming, "together")
                guest.togglePlayback()
                guest.seekMs(4200)
                until { host.track?.id == songs[1].id && !host.playing && host.positionMs == 4200L }
                assertEquals(4, shared.reports)
                b.leave()
                assertNull(b.room)
                assertNotNull(shared.room(1u))
            } finally { receiving.cancelAndJoin() }
        } finally { a.leave(); sending.cancelAndJoin() }
    }

    @Test fun readsOfficialInvitationAndRejectsUnrelatedLinks() {
        val invite = RoomInvitation("abc-123", 123u)
        assertEquals(invite, RoomInvitation.parse("和我一起听 " + invite.url() + " (@网易云音乐)"))
        assertNull(RoomInvitation.parse("https://example.com/?roomId=abc-123&inviterId=123"))
    }
}

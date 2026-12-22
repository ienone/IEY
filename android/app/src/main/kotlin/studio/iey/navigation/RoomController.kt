package studio.iey.navigation

import androidx.compose.runtime.*
import studio.iey.data.*
import studio.iey.bindings.RoomSession

// A new controller owns the native session and pending work for one room.
// Identity also distinguishes leaving and immediately rejoining the same room.
internal sealed class RoomController(
    protected val s: PlayerState,
    val me: ULong,
    initial: ListeningRoom,
) {
    val sync = RoomSession().apply { attach(me, initial.id) }
    val roomId = initial.id
    var room by mutableStateOf(initial)
        protected set
    protected val session get() = s.together
    protected val api get() = s.repository
    fun active() = session.playback === this && s.account?.id == me

    abstract suspend fun follow()
    abstract suspend fun addSongs(unique: List<TrackSummary>, added: (TrackSummary) -> Unit)
}

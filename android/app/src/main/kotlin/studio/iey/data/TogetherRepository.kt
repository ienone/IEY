package studio.iey.data

data class ListeningRoom(val id: String, val members: List<String>, val memberIds: Set<ULong> = emptySet())
data class RoomPlayback(val song: ULong, val sender: ULong, val playing: Boolean, val position: Long, val sequence: ULong)
data class RoomCommand(val former: ULong, val song: ULong, val action: String, val playing: Boolean, val position: Long)

data class RoomSnapshot(val playback: RoomPlayback?, val order: List<ULong>)

data class RoomConnection(val room: ListeningRoom, val created: Boolean, val conflict: Boolean)

interface TogetherRepository {
    suspend fun room(owner: ULong): ListeningRoom?
    suspend fun connectPair(owner: ULong, room: String?, inviter: ULong?): RoomConnection
    suspend fun leaveRoom(owner: ULong, room: String)
    suspend fun roomPlayback(owner: ULong, room: String, song: ULong, order: List<ULong>): RoomSnapshot
    suspend fun publishQueue(owner: ULong, room: String, song: ULong, order: List<ULong>, sequence: ULong)
    suspend fun roomHeartbeat(owner: ULong, room: String, song: ULong, playing: Boolean, position: Long)
    suspend fun reportRoomPlayback(owner: ULong, room: String, command: RoomCommand, sequence: ULong)
    suspend fun roomTracks(owner: ULong, ids: List<ULong>): List<TrackSummary>
}

package studio.iey.data

data class ListeningRoom(val id: String, val members: List<String>, val memberIds: Set<ULong> = emptySet())
data class RoomPlayback(val song: ULong, val sender: ULong, val playing: Boolean, val position: Long, val sequence: ULong)
data class RoomCommand(val former: ULong, val song: ULong, val action: String, val playing: Boolean, val position: Long)

data class RoomSnapshot(val playback: RoomPlayback?, val order: List<ULong>)

data class RoomConnection(val room: ListeningRoom, val created: Boolean, val conflict: Boolean)

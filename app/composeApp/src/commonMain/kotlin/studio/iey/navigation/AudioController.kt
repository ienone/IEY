package studio.iey.navigation

interface AudioController {
    fun play(id: ULong)

    fun toggle(id: ULong)

    fun seek(id: ULong, positionMs: Long)

    suspend fun synchronize(player: PlayerState)
}

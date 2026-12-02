package studio.iey.navigation

interface AudioController {
    fun play(id: ULong)
    fun playFrom(id: ULong, positionMs: Long) {
        play(id)
        seek(id, positionMs)
    }

    fun pause()

    fun stop()

    fun toggle(id: ULong)

    fun seek(id: ULong, positionMs: Long)

    /** Oldest-to-newest stereo RMS levels (unsigned bytes), for this playing selection only. */
    fun waveform(id: ULong): ByteArray? = null

    fun setVolume(volume: Float)

    suspend fun synchronize(player: PlayerState)
}

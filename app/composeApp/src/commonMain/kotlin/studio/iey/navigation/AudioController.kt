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

    /** Simultaneous frequency bands, ordered bass to treble (unsigned levels 0–255). */
    suspend fun waveform(id: ULong): ByteArray? = null

    fun setVolume(volume: Float)

    suspend fun synchronize(player: PlayerState)
}

internal data class EqualizerSettings(val bands: List<Int> = List(5) { 0 }, val balance: Int = 0) {
    fun encode() = (bands + balance).joinToString(",")
    companion object {
        fun decode(text: String): EqualizerSettings {
            val values = text.split(',').map { it.toIntOrNull() ?: return EqualizerSettings() }
            if (values.size != 6 || values.take(5).any { it !in -12..12 } || values.last() !in -100..100)
                return EqualizerSettings()
            return EqualizerSettings(values.take(5), values.last())
        }
    }
}

internal interface EqualizerOutput {
    fun equalize(bands: List<Int>, balance: Int)
}

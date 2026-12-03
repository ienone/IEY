package studio.iey.navigation

internal data class ListenReport(val owner: ULong, val song: ULong, val source: ULong?, val seconds: UInt)

// Count advancing audio only. Pauses, seeks and a change of listener break the interval.
internal class HeardTime {
    private var version = -1
    private var listener: ULong? = null
    private var previous: Long? = null
    private var total = 0L

    fun discontinuity() { previous = null }
    fun reset() { discontinuity(); total = 0 }

    fun sample(selection: Int, owner: ULong?, position: Long, playing: Boolean) {
        if (selection != version || owner != listener) {
            reset()
            version = selection
            listener = owner
        }
        previous?.let { last ->
            val delta = position - last
            if (delta in 1L..2000L) total += delta
        }
        previous = if (playing) position else null
    }

    fun finish(selection: Int, owner: ULong?): UInt {
        val seconds = if (selection == version && owner == listener) (total / 1000).toUInt() else 0u
        reset()
        return seconds
    }
}

package studio.iey.navigation

internal data class ListenReport(val owner: ULong, val song: ULong, val source: ULong?, val seconds: UInt)

internal expect class HeardTime() {
    fun discontinuity()
    fun reset()
    fun sample(selection: Int, owner: ULong?, position: Long, playing: Boolean)
    fun finish(selection: Int, owner: ULong?): UInt
}

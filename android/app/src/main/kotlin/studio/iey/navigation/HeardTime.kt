package studio.iey.navigation

internal data class ListenReport(val owner: ULong, val song: ULong, val source: ULong?, val seconds: UInt)

internal interface HeardTime {
    fun discontinuity()
    fun reset()
    fun sample(selection: Int, owner: ULong?, position: Long, playing: Boolean)
    fun finish(selection: Int, owner: ULong?): UInt
}

internal fun createHeardTime(): HeardTime = object : HeardTime {
    private val clock = studio.iey.bindings.ListenClock()
    override fun discontinuity() = clock.discontinuity()
    override fun reset() = clock.reset()
    override fun sample(selection: Int, owner: ULong?, position: Long, playing: Boolean) =
        clock.sample(selection, owner, position, playing)
    override fun finish(selection: Int, owner: ULong?) = clock.finish(selection, owner)
}

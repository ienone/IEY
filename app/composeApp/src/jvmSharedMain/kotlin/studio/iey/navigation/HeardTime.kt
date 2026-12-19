package studio.iey.navigation

internal actual fun createHeardTime(): HeardTime = object : HeardTime {
    private val clock = studio.iey.bindings.ListenClock()
    override fun discontinuity() = clock.discontinuity()
    override fun reset() = clock.reset()
    override fun sample(selection: Int, owner: ULong?, position: Long, playing: Boolean) =
        clock.sample(selection, owner, position, playing)
    override fun finish(selection: Int, owner: ULong?) = clock.finish(selection, owner)
}

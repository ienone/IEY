package studio.iey.navigation

internal actual class HeardTime actual constructor() {
    private val clock = studio.iey.bindings.ListenClock()
    actual fun discontinuity() = clock.discontinuity()
    actual fun reset() = clock.reset()
    actual fun sample(selection: Int, owner: ULong?, position: Long, playing: Boolean) =
        clock.sample(selection, owner, position, playing)
    actual fun finish(selection: Int, owner: ULong?) = clock.finish(selection, owner)
}

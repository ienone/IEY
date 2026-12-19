package studio.iey.navigation

internal actual class PageIndex actual constructor() {
    private val index = studio.iey.bindings.PageIndex()
    actual fun accept(ids: List<ULong>) = index.accept(ids)
}

package studio.iey.navigation

internal actual fun createPageIndex(): PageIndex = object : PageIndex {
    private val index = studio.iey.bindings.PageIndex()
    override fun accept(ids: List<ULong>) = index.accept(ids)
}

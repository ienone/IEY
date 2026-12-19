package studio.iey.navigation

internal fun createPageIndex(): PageIndex = object : PageIndex {
    private val index = studio.iey.bindings.PageIndex()
    override fun accept(ids: List<ULong>) = index.accept(ids)
}

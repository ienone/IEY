package studio.iey.navigation

// Published snapshots stay immutable for playback queues. Only check IDs in
// the incoming batch and share the existing list storage when appending.
internal fun createPageIndex(): PageIndex = object : PageIndex {
    private val index = studio.iey.bindings.PageIndex()
    override fun accept(ids: List<ULong>) = index.accept(ids)
}

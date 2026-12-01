package studio.iey.data

data class SearchHistory(val enabled: Boolean = true, val terms: List<String> = emptyList()) {
    fun adding(query: String): SearchHistory {
        val term = query.trim().replace(Regex("\\s+"), " ")
        if (!enabled || term.isEmpty() || term.length > 160) return this
        return copy(terms = (listOf(term) + terms.filterNot { it.equals(term, ignoreCase = true) }).take(12))
    }

    companion object {
        fun restore(enabled: Boolean, saved: String): SearchHistory {
            if (!enabled) return SearchHistory(enabled = false)
            return saved.lineSequence().take(12).toList().asReversed().fold(SearchHistory()) { history, term ->
                history.adding(term)
            }
        }
    }
}

interface SearchHistoryStore {
    fun read(): SearchHistory
    fun save(value: SearchHistory)
}

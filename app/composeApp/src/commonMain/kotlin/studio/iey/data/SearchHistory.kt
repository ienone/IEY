package studio.iey.data

data class SearchHistory(val enabled: Boolean = true, val terms: List<String> = emptyList()) {
    fun adding(query: String) = if (enabled) copy(terms = searchHistory(terms, query)) else this

    companion object {
        fun restore(enabled: Boolean, saved: String) =
            if (enabled) SearchHistory(terms = searchHistory(saved.lines(), null)) else SearchHistory(enabled = false)
    }
}

internal expect fun searchHistory(terms: List<String>, query: String?): List<String>

interface SearchHistoryStore {
    fun read(): SearchHistory
    fun save(value: SearchHistory)
}

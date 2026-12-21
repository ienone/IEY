package studio.iey.data

data class SearchHistory(val enabled: Boolean = true, val terms: List<String> = emptyList()) {
    fun adding(query: String) = if (enabled) copy(terms = searchHistory(terms, query)) else this

    companion object {
        fun restore(enabled: Boolean, saved: String) =
            if (enabled) SearchHistory(terms = searchHistory(saved.lines(), null)) else SearchHistory(enabled = false)
    }
}

interface SearchHistoryStore {
    fun read(): SearchHistory
    fun save(value: SearchHistory)
}

private val whitespace = Regex("""\p{IsWhite_Space}+""")

private fun searchHistory(terms: List<String>, query: String?): List<String> =
    (listOfNotNull(query) + terms.take(12))
        .map { it.replace(whitespace, " ").trim() }
        .filter { it.length in 1..160 }
        .distinctBy { it.lowercase() }
        .take(12)

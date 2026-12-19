package studio.iey.data

internal actual fun searchHistory(terms: List<String>, query: String?) = studio.iey.bindings.searchHistory(terms, query)

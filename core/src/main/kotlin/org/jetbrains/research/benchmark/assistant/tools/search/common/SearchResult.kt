package org.jetbrains.research.benchmark.assistant.tools.search.common

data class SearchResult<T>(
    val items: List<T>,
    val cursor: SearchCursor,
    val exception: Exception? = null,
    val unfinished: List<T> = emptyList(),
)

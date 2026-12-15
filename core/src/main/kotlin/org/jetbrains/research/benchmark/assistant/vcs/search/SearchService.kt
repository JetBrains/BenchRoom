package org.jetbrains.research.benchmark.assistant.vcs.search

import kotlinx.coroutines.flow.Flow
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

interface SearchService {
    fun searchRepositories(
        filters: List<RepositoryFilter>,
        cursor: SearchCursor = SearchCursor.INITIAL,
    ): Flow<Pair<Repository, SearchCursor>>
}

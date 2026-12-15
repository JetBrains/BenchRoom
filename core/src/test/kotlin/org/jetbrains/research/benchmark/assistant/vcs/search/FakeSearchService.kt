package org.jetbrains.research.benchmark.assistant.vcs.search

import kotlinx.coroutines.flow.Flow
import org.jetbrains.research.benchmark.assistant.tools.search.common.InvalidCursorException
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakePaginatedItems
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class FakeSearchService(
    val pageLimit: Int = 100
) : SearchService {

    companion object {
        val INVALID_CURSOR = SearchCursor("invalid_expired_cursor", 0)
    }

    private val repoItems = FakePaginatedItems<Repository>(pageLimit)

    override fun searchRepositories(
        filters: List<RepositoryFilter>,
        cursor: SearchCursor,
    ): Flow<Pair<Repository, SearchCursor>> {
        if (cursor == INVALID_CURSOR) throw InvalidCursorException("INVALID_CURSOR_ARGUMENTS")
        return repoItems.asFlow(cursor.pageCursor, cursor.index)
    }

    fun addRepositories(repos: List<Repository>) {
        repoItems.add(repos)
    }
}

package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page

/**
 * An export that reads its tasks a page at a time, so it never holds more than one page of them.
 *
 * [readPage] is keyset-paged (rows after `after`, in id order): a run can change the set between
 * pages, and an offset would then duplicate or drop tasks.
 */
abstract class PagedTaskExport(
    private val pageSize: Int,
    private val readPage: suspend (after: String?, limit: Int) -> List<TaskInstance>,
) {

    companion object {
        /** Rows held at once. Each carries full patches, so heap is traded for round trips. */
        const val PAGE_SIZE = Page.MAX_LIMIT
    }

    /** Visits every task [readPage] returns, in its order. */
    protected suspend fun forEachTask(action: suspend (TaskInstance) -> Unit) {
        var after: String? = null
        while (true) {
            val page = readPage(after, pageSize)
            for (task in page) action(task)
            // A short page is the last one; asking again would only cost a query to learn that.
            if (page.size < pageSize) break
            after = page.last().instanceId
        }
    }
}

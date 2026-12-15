package org.jetbrains.research.benchmark.assistant.tools.search.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

@Serializable
data class SearchCursor(
    val pageCursor: String?,
    val index: Int,
    /**
     * Upper bound on stargazers for the current search "window". GitHub's search API returns at most
     * 1000 results per query, so repository search walks the stars-desc ordering in windows, lowering
     * this bound to the star count of the last repo seen once a window is exhausted. Null means the
     * first (unbounded) window. Persisting it lets a resumed search continue from the correct window.
     */
    val maxStars: Int? = null,
) {
    /** The [Page] this cursor points into; [index] is the item's position on that page. */
    val page: Page get() = Page(pageCursor, maxStars)

    companion object {
        val INITIAL = SearchCursor(null, -1)

        private val json = Json { prettyPrint = true }

        suspend fun load(file: Path, key: String): SearchCursor? = withContext(Dispatchers.IO) {
            if (!Files.exists(file)) return@withContext null
            val map = json.decodeFromString<Map<String, SearchCursor>>(Files.readString(file))
            map[key]
        }

        suspend fun save(file: Path, key: String, cursor: SearchCursor) = withContext(Dispatchers.IO) {
            val existing = if (Files.exists(file)) {
                json.decodeFromString<Map<String, SearchCursor>>(Files.readString(file))
            } else {
                emptyMap()
            }
            val updated = existing + (key to cursor)
            Files.createDirectories(file.parent)
            Files.writeString(file, json.encodeToString(updated))
        }
    }
}

/**
 * One page of search results. [cursor] is GitHub's positional page cursor (null = first page), scoped to
 * a star "window" bounded above by [maxStars] (null = the first, unbounded window).
 *
 * Both fields are needed to identify a page: GitHub's cursors are positional (`cursor:<offset>`) and so
 * repeat across windows — `cursor:700` points at a different repo in the first window than in a
 * `stars:<=N` one — meaning the cursor string alone is ambiguous.
 */
data class Page(val cursor: String?, val maxStars: Int? = null)

/**
 * Computes the cursor position to resume a paginated search from, on [lastPage] (the last page reached).
 *
 * A page holds items indexed 0..N. [ConcurrentSearch] processes them in parallel, so when a search is
 * interrupted (e.g. enough results found) some items may be left unprocessed, leaving gaps in the index
 * sequence. To avoid skipping them next run, we resume at the last index reachable without a gap — from
 * 0, or from [startingCursor]'s index if this run began on [lastPage].
 *
 * Example: if indexes [0, 1, 2, 4, 5] were processed, the resume index is 2 (index 3 was missed).
 *
 * If nothing was processed, returns [startingCursor] unchanged.
 */
fun List<SearchCursor>.toResumeCursor(
    startingCursor: SearchCursor,
    lastPage: Page,
): SearchCursor {
    if (isEmpty()) return startingCursor

    val processedIndices = filter { it.page == lastPage }.map { it.index }
    val startIndex = if (startingCursor.page == lastPage) startingCursor.index else -1
    val resumeIndex = lastContinuousIndex(startIndex, processedIndices)

    return SearchCursor(lastPage.cursor, resumeIndex, lastPage.maxStars)
}

/** The last index reachable from [startingIndex] via a gap-free run of [indexes] (e.g. 2 for {0,1,2,4}). */
private fun lastContinuousIndex(startingIndex: Int, indexes: Collection<Int>): Int {
    val present = indexes.toSet()
    var last = startingIndex
    while (present.contains(last + 1)) last++
    return last
}

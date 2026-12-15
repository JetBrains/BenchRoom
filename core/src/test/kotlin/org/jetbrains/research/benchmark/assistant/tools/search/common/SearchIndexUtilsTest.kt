package org.jetbrains.research.benchmark.assistant.tools.search.common

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class SearchIndexUtilsTest {

    @Test
    fun `toResumeCursor with empty list returns startingCursor`() {
        val startingCursor = SearchCursor("page1", 5)
        val result = emptyList<SearchCursor>().toResumeCursor(startingCursor, Page("page1"))
        assertEquals(startingCursor, result)
    }

    @Test
    fun `toResumeCursor with continuous indexes from fresh start`() {
        val indexes = listOf(
            SearchCursor("page1", 0),
            SearchCursor("page1", 1),
            SearchCursor("page1", 2),
        )
        val result = indexes.toResumeCursor(SearchCursor.INITIAL, Page("page1"))
        assertEquals(SearchCursor("page1", 2), result)
    }

    @Test
    fun `toResumeCursor with gap at index 0 makes no progress`() {
        val indexes = listOf(
            SearchCursor("page1", 1),
            SearchCursor("page1", 2),
            SearchCursor("page1", 3),
        )
        val result = indexes.toResumeCursor(SearchCursor.INITIAL, Page("page1"))
        assertEquals(SearchCursor("page1", -1), result)
    }

    @Test
    fun `toResumeCursor resumes mid-page from startingCursor`() {
        val indexes = listOf(
            SearchCursor("page1", 3),
            SearchCursor("page1", 4),
        )
        val result = indexes.toResumeCursor(SearchCursor("page1", 2), Page("page1"))
        assertEquals(SearchCursor("page1", 4), result)
    }

    @Test
    fun `toResumeCursor detects gap when resuming mid-page`() {
        val indexes = listOf(
            SearchCursor("page1", 4),
            SearchCursor("page1", 5),
        )
        val result = indexes.toResumeCursor(SearchCursor("page1", 2), Page("page1"))
        assertEquals(SearchCursor("page1", 2), result)
    }

    @Test
    fun `toResumeCursor resets index on page transition`() {
        val indexes = listOf(
            SearchCursor("page2", 0),
            SearchCursor("page2", 1),
        )
        val result = indexes.toResumeCursor(SearchCursor("page1", 50), Page("page2"))
        assertEquals(SearchCursor("page2", 1), result)
    }

    @Test
    fun `toResumeCursor with full page`() {
        val indexes = (0..99).map { SearchCursor("page1", it) }
        val result = indexes.toResumeCursor(SearchCursor.INITIAL, Page("page1"))
        assertEquals(SearchCursor("page1", 99), result)
    }

    @Test
    fun `toResumeCursor stops at gap in middle`() {
        val indexes = listOf(
            SearchCursor("page1", 0),
            SearchCursor("page1", 1),
            SearchCursor("page1", 2),
            SearchCursor("page1", 4),
            SearchCursor("page1", 5),
        )
        val result = indexes.toResumeCursor(SearchCursor.INITIAL, Page("page1"))
        assertEquals(SearchCursor("page1", 2), result)
    }

    @Test
    fun `toResumeCursor disambiguates the same cursor across star windows`() {
        // GitHub's positional cursors repeat across windows: the same "cursor" string appears in the
        // first (unbounded) window and in a stars:<=N window, pointing at different repos. The resume
        // point must use only the items from the window we actually stopped in.
        val processed = listOf(
            SearchCursor("cursor", 0, maxStars = null),   // first window
            SearchCursor("cursor", 1, maxStars = null),
            SearchCursor("cursor", 0, maxStars = 968),    // second window, identical cursor string
            SearchCursor("cursor", 1, maxStars = 968),
            SearchCursor("cursor", 2, maxStars = 968),
        )
        val lastPage = Page("cursor", maxStars = 968)

        val result = processed.toResumeCursor(SearchCursor.INITIAL, lastPage)

        // Only the three second-window items count, and the window (968) must be carried over.
        assertEquals(SearchCursor("cursor", 2, maxStars = 968), result)
    }
}

package org.jetbrains.research.benchmark.assistant.tools.search.common

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.RateLimitExceededException
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class ConcurrentSearchTest {

    private class IntFilter()

    @Test
    fun `execute collects no items when all filtered out and tracks last cursor`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
            }
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = { _, _ -> false },
            stopWhenAcceptedCountReaches = 1,
            concurrency = 30,
        )

        val result = search.execute()

        assertEquals(emptyList(), result.items, "No items should be accepted")
        assertEquals(SearchCursor("page1", 2), result.cursor, "Cursor should reflect last processed position")
        assertNull(result.exception, "No error expected when flow completes normally")
    }

    @Test
    fun `execute reports error when flow throws before any item is processed`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                throw RuntimeException("Error in flow")
            }
        }
        var acceptedCallbacks = 0
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            onItemAccepted = { acceptedCallbacks++ },
            stopWhenAcceptedCountReaches = 1,
            concurrency = 2,
        )

        val result = search.execute()

        assertEquals(emptyList(), result.items, "No items should be accepted when flow fails immediately")
        assertEquals(SearchCursor.INITIAL, result.cursor, "Cursor should be INITIAL when no items processed")
        assertNotNull(result.exception, "Error message should be included when exception occurs")
        assert(result.exception?.message?.contains("Error in flow") == true) { "Error should contain original exception message" }
        assertEquals(0, acceptedCallbacks, "onItemAccepted should not be called")
    }

    @Test
    fun `execute collects expected items and updates last cursor`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
                emit(4)
                emit(5)
            }
        }
        var acceptedCallbacks = 0
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = { item, _ -> item % 2 == 0 },
            onItemAccepted = { acceptedCallbacks++ },
            stopWhenAcceptedCountReaches = 3,
        )

        val result = search.execute()

        assertEquals(listOf(2, 4), result.items, "Should collect the first two even numbers in order")
        assertNull(result.exception, "No error expected when flow completes normally")
        assertEquals(2, acceptedCallbacks, "onItemAccepted should be called for each accepted item")
    }

    @Test
    fun `waits for in-flight jobs when the flow ends before they finish`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
            }
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = { item, _ ->
                if (item == 3) {
                    delay(200)
                } else {
                    delay(10)
                }
                true
            },
            stopWhenAcceptedCountReaches = 3,
            concurrency = 3,
        )

        val result = search.execute()

        assertEquals(listOf(1, 2, 3), result.items)
        assertNull(result.exception)
    }

    @Test
    fun `bonus mode prints early result and keeps items from jobs still running`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
            }
        }
        var acceptedCallbacks = 0
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = { item, _ ->
                if (item == 3) delay(2000) else delay(10)
                true
            },
            onItemAccepted = { acceptedCallbacks++ },
            stopWhenAcceptedCountReaches = 1,
            concurrency = 2,
        )

        val output = capturingStdout { search.execute() }

        assertEquals(listOf(1, 2, 3), output.result.items, "Item 3 was still filtering at the stop, and finished in time")
        assertEquals(3, acceptedCallbacks)
        assertNull(output.result.exception)
        assertEquals(emptyList(), output.result.unfinished, "Nothing was cancelled, so nothing was skipped")
        assertTrue(output.text.contains("Initial result of searching for test-search"))
        assertTrue(output.text.contains("1 more test-search still being checked"), "Should report the bonus job count")
        assertTrue(output.text.contains("Final result of searching for test-search"))
    }

    @Test
    fun `bonus mode cancels long-running bonus jobs on timeout`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
            }
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = { item, _ ->
                if (item == 3) delay(11.minutes) else delay(10)
                true
            },
            stopWhenAcceptedCountReaches = 1,
            concurrency = 2,
        )

        val result = search.execute()

        assertEquals(listOf(1, 2), result.items)
        assertNull(result.exception)
        assertEquals(
            SearchCursor("page1", 2), result.cursor,
            "Item 3 never finished filtering, but its cursor was recorded before the filter ran, so it is skipped"
        )
        assertEquals(listOf(3), result.unfinished, "The cancelled item is reported as never checked")
    }

    @Test
    fun `mixed null and non-null cursors only update lastCursor when non-null`() = runTest {
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1) // null cursor
                emit(2) // c1
                emit(3) // null cursor
            }
        }
        val extractSearchCursor: (Int) -> SearchCursor = { item ->
            when (item) {
                2 -> SearchCursor("c1", 0)
                else -> SearchCursor(null, item - 1)
            }
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            extractSearchCursor = extractSearchCursor,
            concurrency = 2,
        )

        val result = search.execute()

        assertEquals(listOf(1, 2, 3), result.items)
        assertEquals("c1", result.cursor?.pageCursor, "Last cursor should remain the last non-null value 'c1'")
        assertNull(result.exception)
    }

    @Test
    fun `filter throwing RateLimitExceededException includes exception in result`() = runTest {
        val rateLimitException = RateLimitExceededException(Instant.parse("2026-03-04T12:00:00Z"))

        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
            }
        }
        val itemPassesFilters: suspend (Int, List<IntFilter>) -> Boolean = { _, _ ->
            throw rateLimitException
        }

        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = itemPassesFilters
        )

        val result = search.execute()

        assertEquals(rateLimitException, result.exception)
    }

    @Test
    fun `filter throwing CredentialRejectedException stops the search instead of returning what it found`() = runTest {
        val search = intConcurrentSearch(
            itemFlowProvider = { flow { emit(1); emit(2) } },
            itemPassesFilters = { _, _ -> throw CredentialRejectedException("YouTrack rejected the YouTrack token") },
        )

        assertFailsWith<CredentialRejectedException> { search.execute() }
    }

    @Test
    fun `itemFlowProvider throwing RateLimitExceededException includes exception in result`() = runTest {
        val rateLimitException = RateLimitExceededException(Instant.parse("2026-03-04T12:00:00Z"))
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            throw rateLimitException
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
        )
        val result = search.execute()
        assertEquals(rateLimitException, result.exception)
    }

    @Test
    fun `execute returns resume cursor reflecting partial progress when flow throws after some items`() = runTest {
        val rateLimitException = RateLimitExceededException(Instant.parse("2026-03-04T12:00:00Z"))
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
                delay(1) // let launched jobs complete before throwing
                throw rateLimitException
            }
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            stopWhenAcceptedCountReaches = 10,
            concurrency = 3,
        )

        val result = search.execute()

        assertEquals(SearchCursor("page1", 2), result.cursor, "Resume cursor should reflect processed items, not INITIAL")
    }

    @Test
    fun `execute returns resume cursor including item whose filter threw`() = runTest {
        val rateLimitException = RateLimitExceededException(Instant.parse("2026-03-04T12:00:00Z"))
        val itemFlowProvider: (SearchCursor) -> Flow<Int> = { _ ->
            flow {
                emit(1)
                emit(2)
                emit(3)
            }
        }
        val search = intConcurrentSearch(
            itemFlowProvider = itemFlowProvider,
            itemPassesFilters = { item, _ ->
                if (item == 2) throw rateLimitException
                true
            },
            stopWhenAcceptedCountReaches = 10,
        )

        val result = search.execute()

        assertEquals(
            SearchCursor("page1", 1), result.cursor,
            "Resume cursor should include item 2's index (cursor recorded before filter runs)"
        )
    }

    private fun intConcurrentSearch(
        itemFlowProvider: (SearchCursor) -> Flow<Int>,
        itemPassesFilters: suspend (Int, List<IntFilter>) -> Boolean = { _, _ -> true },
        onItemAccepted: (Int) -> Unit = {},
        progressLabel: String = "test-search",
        extractSearchCursor: (Int) -> SearchCursor = { item -> SearchCursor("page1", item - 1) },
        stopWhenAcceptedCountReaches: Int = 10,
        filters: List<IntFilter> = emptyList(),
        concurrency: Int = 1,
    ) = ConcurrentSearch(
        itemFlowProvider = itemFlowProvider,
        itemPassesFilters = itemPassesFilters,
        onItemAccepted = onItemAccepted,
        progressLabel = progressLabel,
        extractSearchCursor = extractSearchCursor,
        stopWhenAcceptedCountReaches = stopWhenAcceptedCountReaches,
        startingCursor = SearchCursor.INITIAL,
        filters = filters,
        concurrency = concurrency,
    )

    private class CapturedRun<T>(val result: T, val text: String)

    /** Runs [block] with stdout redirected, so the progress output it prints can be asserted on. */
    private suspend fun <T> capturingStdout(block: suspend () -> T): CapturedRun<T> {
        val original = System.out
        val buffer = ByteArrayOutputStream()
        val stream = PrintStream(buffer)
        System.setOut(stream)
        try {
            val result = block()
            stream.flush()
            return CapturedRun(result, buffer.toString())
        } finally {
            System.setOut(original)
        }
    }
}

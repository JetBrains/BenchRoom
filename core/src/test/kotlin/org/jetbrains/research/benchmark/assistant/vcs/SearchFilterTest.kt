package org.jetbrains.research.benchmark.assistant.vcs

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.filters.PullRequestFilter
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchFilterTest {

    val pr1 = TestDataFactory.dummyPullRequest(1)
    val pr2 = TestDataFactory.dummyPullRequest(2)

    @Test
    fun `test passesFilters returns true when all filters pass`() = runTest {
        val filters = listOf(FakeSearchFilter(listOf(pr1)))
        val result = passesFilters(pr1, filters)
        assertTrue(result)
    }

    @Test
    fun `test passesFilters returns false when any filter fails`() = runTest {
        val filters = listOf(FakeSearchFilter(listOf(pr1)))
        val result = passesFilters(pr2, filters)
        assertFalse(result)
    }

    @Test
    fun `test filter execution order`() = runTest {
        // Define concrete filters (no mocks): non-expensive fails; expensive would throw if invoked
        class NonExpensiveAlwaysFalse : PullRequestFilter() {
            override suspend fun validate(pr: PullRequest): Boolean = false
        }

        class ExpensiveThrowing : PullRequestFilter() {
            override val isExpensive: Boolean get() = true
            override suspend fun validate(pr: PullRequest): Boolean {
                throw AssertionError("Expensive filter should not be called when a non-expensive one fails")
            }
        }

        val filters = listOf(ExpensiveThrowing(), NonExpensiveAlwaysFalse())

        val result = passesFilters(pr1, filters)
        assertFalse(result)
    }

    @Test
    fun `test safeValidate propagates GraphQLNotSupportedException`() = runTest {
        val filter = object : SearchFilter<PullRequest>() {
            override suspend fun validate(item: PullRequest): Boolean {
                throw GraphQLNotSupportedException("GraphQL not supported")
            }
            override fun toString(): String = "ThrowingFilter"
        }

        assertFailsWith<GraphQLNotSupportedException> { filter.safeValidate(pr1) }
    }

    @Test
    fun `safeValidate rejects an item the filter failed to check`() = runTest {
        val filter = ThrowingFilter(IllegalStateException("LLM request failed"))

        assertFalse(filter.safeValidate(pr1))
    }

    @Test
    fun `safeValidate propagates CredentialRejectedException`() = runTest {
        val filter = ThrowingFilter(CredentialRejectedException("YouTrack rejected the YouTrack token"))

        assertFailsWith<CredentialRejectedException> { filter.safeValidate(pr1) }
    }

    @Test
    fun `onDecision is invoked once per evaluated filter on accept`() = runTest {
        val filterA = NamedAcceptingFilter("A")
        val filterB = NamedAcceptingFilter("B")
        val decisions = mutableListOf<Pair<String, Boolean>>()

        val result = passesFilters(pr1, listOf(filterA, filterB)) { id, accepted ->
            decisions += id to accepted
        }

        assertTrue(result)
        assertEquals(listOf("A" to true, "B" to true), decisions)
    }

    @Test
    fun `onDecision short-circuits after a rejection`() = runTest {
        val rejecting = NamedRejectingFilter("Reject")
        val expensive = ExpensiveAcceptingFilter("Expensive")
        val decisions = mutableListOf<Pair<String, Boolean>>()

        val result = passesFilters(pr1, listOf(rejecting, expensive)) { id, accepted ->
            decisions += id to accepted
        }

        assertFalse(result)
        assertEquals(listOf("Reject" to false), decisions)
    }

    @Test
    fun `onDecision uses overridden filterId`() = runTest {
        val filter = object : PullRequestFilter() {
            override val filterId: String = "MyCustomId"
            override suspend fun validate(item: PullRequest): Boolean = false
        }
        val decisions = mutableListOf<Pair<String, Boolean>>()

        passesFilters(pr1, listOf(filter)) { id, accepted -> decisions += id to accepted }

        assertEquals(listOf("MyCustomId" to false), decisions)
    }

    @Test
    fun `default filterId is the simple class name`() {
        val filter = DefaultIdAcceptingFilter()
        assertEquals("DefaultIdAcceptingFilter", filter.filterId)
    }

    private class FakeSearchFilter(
        val itemsToValidate: List<PullRequest>
    ): SearchFilter<PullRequest>() {
        override suspend fun validate(item: PullRequest): Boolean {
            return item in itemsToValidate
        }

        override fun toString(): String {
            TODO("Not yet implemented")
        }
    }

    private class NamedAcceptingFilter(override val filterId: String) : PullRequestFilter() {
        override suspend fun validate(item: PullRequest): Boolean = true
    }

    private class NamedRejectingFilter(override val filterId: String) : PullRequestFilter() {
        override suspend fun validate(item: PullRequest): Boolean = false
    }

    private class ExpensiveAcceptingFilter(override val filterId: String) : PullRequestFilter() {
        override val isExpensive: Boolean get() = true
        override suspend fun validate(item: PullRequest): Boolean = true
    }

    private class DefaultIdAcceptingFilter : PullRequestFilter() {
        override suspend fun validate(item: PullRequest): Boolean = true
    }

    private class ThrowingFilter(private val exception: Exception) : PullRequestFilter() {
        override suspend fun validate(item: PullRequest): Boolean = throw exception
    }

}

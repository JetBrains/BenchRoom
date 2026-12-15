package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IsInternalFilterTest : RepositoryFilterTest() {

    private val graphQlSupportingRepoService = FakeRepoService(supportsGraphQL = true)

    @Test
    fun `test getGraphQLFilter returns is internal pair`() {
        val filter = IsInternalFilter(graphQlSupportingRepoService)

        val result = filter.getGraphQLFilter()

        assertEquals("is", result.first, "First part of the pair should be 'is'")
        assertEquals("internal", result.second, "Second part of the pair should be 'internal'")
    }

    @Test
    fun `test validate returns true when graphql is supported`() = runTest {
        val filter = IsInternalFilter(graphQlSupportingRepoService)
        val repo = createMockRepository()

        val result = filter.validate(repo)

        assertTrue(result, "validate should return true when GraphQL is supported")
    }

    @Test
    fun `test validate throws GraphQLNotSupportedException when graphql is not supported`() = runTest {
        val filter = IsInternalFilter(FakeRepoService(supportsGraphQL = false))
        val repo = createMockRepository()

        assertFailsWith<GraphQLNotSupportedException> { filter.validate(repo) }
    }
}

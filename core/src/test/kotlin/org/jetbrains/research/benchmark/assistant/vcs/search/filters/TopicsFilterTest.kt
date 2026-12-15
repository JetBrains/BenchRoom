package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class TopicsFilterTest : RepositoryFilterTest() {

    private val graphQlSupportingRepoService = FakeRepoService(supportsGraphQL = true)

    @Test
    fun `test getGraphQLFilter returns correct pair for non-blank topic`() {
        // Setup
        val topic = "kotlin"
        val filter = TopicsFilter(topic, graphQlSupportingRepoService)

        // Execute
        val result = filter.getGraphQLFilter()

        // Verify
        assertEquals("topic", result?.first, "First part of the pair should be 'topic'")
        assertEquals(topic, result?.second, "Second part of the pair should be the topic value")
    }

    @Test
    fun `test getGraphQLFilter returns null for blank topic`() {
        // Setup
        val filter = TopicsFilter("", graphQlSupportingRepoService)

        // Execute
        val result = filter.getGraphQLFilter()

        // Verify
        assertNull(result, "getGraphQLFilter should return null for blank topic")
    }

    @Test
    fun `test validate returns true when graphql is supported`() = runTest {
        // Setup
        val filter = TopicsFilter("kotlin", graphQlSupportingRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "validate should return true when GraphQL is supported")
    }

    @Test
    fun `test validate throws GraphQLNotSupportedException when graphql is not supported`() = runTest {
        // Setup
        val filter = TopicsFilter("kotlin", FakeRepoService(supportsGraphQL = false))
        val repo = createMockRepository()

        // Execute & Verify
        assertFailsWith<GraphQLNotSupportedException> { filter.validate(repo) }
    }
}

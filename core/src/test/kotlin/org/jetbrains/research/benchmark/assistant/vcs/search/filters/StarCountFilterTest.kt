package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.StarCountFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.starsQualifierCappedAt
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class StarCountFilterTest : RepositoryFilterTest() {

    val graphQlSupportingRepoService = FakeRepoService(supportsGraphQL = true)

    @Test
    fun `test getGraphQLFilter returns correct pair`() {
        // Setup
        val minStars = 100
        val filter = StarCountFilter(minStars, repoService = graphQlSupportingRepoService)

        // Execute
        val result = filter.getGraphQLFilter()!!

        // Verify
        assertEquals("stars", result.first, "First part of the pair should be 'stars'")
        assertEquals(">=$minStars", result.second, "Second part of the pair should be '>=minStars' (inclusive)")
    }

    @Test
    fun `test getGraphQLFilter returns inclusive range when maxStars is set`() {
        // Setup
        val filter = StarCountFilter(minStars = 100, maxStars = 500, repoService = graphQlSupportingRepoService)

        // Execute
        val result = filter.getGraphQLFilter()!!

        // Verify: both bounds inclusive -> GitHub's range syntax 100..500.
        assertEquals("stars", result.first, "First part of the pair should be 'stars'")
        assertEquals("100..500", result.second, "Second part should be an inclusive range")
    }

    @Test
    fun `starsQualifierCappedAt tightens the max bound for the window`() {
        fun filter(min: Int, max: Int? = null) = StarCountFilter(min, max, graphQlSupportingRepoService)

        // Window bound tighter than / absent / looser than the configured max.
        assertEquals("stars" to "100..500", filter(100, 800).starsQualifierCappedAt(windowMaxStars = 500))
        assertEquals("stars" to ">=100", filter(100).starsQualifierCappedAt(windowMaxStars = null))
        assertEquals("stars" to "100..500", filter(100, 500).starsQualifierCappedAt(windowMaxStars = 900))

        // No configured filter: only the window bound applies, or nothing at all.
        val noFilter: StarCountFilter? = null
        assertEquals("stars" to "<=500", noFilter.starsQualifierCappedAt(windowMaxStars = 500))
        assertNull(noFilter.starsQualifierCappedAt(windowMaxStars = null), "no bounds -> no qualifier")
    }

    @Test
    fun `test validate returns true when graphql is supported`() = runTest {
        // Setup
        val filter = StarCountFilter(100, repoService = graphQlSupportingRepoService)
        val repo = createMockRepository(stargazerCount = 50)

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "validate should return true when GraphQL is supported")
    }

    @Test
    fun `test validate throws GraphQLNotSupportedException when graphql is not supported`() = runTest {
        // Setup
        val filter = StarCountFilter(100, repoService = FakeRepoService(supportsGraphQL = false))
        val repo = createMockRepository()

        // Execute & Verify
        assertFailsWith<GraphQLNotSupportedException> { filter.validate(repo) }
    }
}

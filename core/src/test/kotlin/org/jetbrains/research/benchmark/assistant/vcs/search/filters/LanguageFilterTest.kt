package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.coVerify
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class LanguageFilterTest : RepositoryFilterTest() {

    val graphQlSupportingRepoService = FakeRepoService(supportsGraphQL = true)

    @Test
    fun `test getGraphQLFilter returns correct pair`() {
        // Setup
        val language = "Kotlin"
        val filter = LanguageFilter(language, graphQlSupportingRepoService)

        // Execute
        val result = filter.getGraphQLFilter()!!

        // Verify
        assertEquals("language", result.first, "First part of the pair should be 'language'")
        assertEquals(language, result.second, "Second part of the pair should be the language value")
    }

    @Test
    fun `test getGraphQLFilter returns null for blank language`() {
        // Setup
        val filter = LanguageFilter("", graphQlSupportingRepoService)

        // Execute
        val result = filter.getGraphQLFilter()

        // Verify
        assertNull(result, "getGraphQLFilter should return null for blank language")
    }

    @Test
    fun `test validate returns true when graphql is supported`() = runTest {
        // Setup
        val filter = LanguageFilter("Kotlin", graphQlSupportingRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "validateRepository should always return true for LanguageFilter")
    }

    @Test
    fun `test validate does not use RepoService if graphql is supported`() = runTest {
        // Setup
        val repoService = mockk<RepoService>()
        every { repoService.supportsGraphQL } returns true
        val filter = LanguageFilter("Kotlin", repoService)
        val repo = createMockRepository()

        // Execute
        filter.validate(repo)

        // Verify that the expensive file search is not invoked when GraphQL handles filtering
        coVerify(exactly = 0) { repoService.findFilesMatchingPattern(any(), any()) }
    }
}

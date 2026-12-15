package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class IsArchivedFilterTest : RepositoryFilterTest() {

    @Test
    fun `test filter accepts non-archived repository`() = runTest {
        // Setup
        val filter = IsArchivedFilter()
        val repo = createMockRepository(isArchived = false)

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Non-archived repository should be accepted")
    }

    @Test
    fun `test filter rejects archived repository`() = runTest {
        // Setup
        val filter = IsArchivedFilter()
        val repo = createMockRepository(isArchived = true)

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertFalse(result, "Archived repository should be rejected")
    }
}
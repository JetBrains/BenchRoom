package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class TestFileCountFilterTest : RepositoryFilterTest() {

    private fun buildProjectPaths(testCount: Int, mainCount: Int): Set<String> {
        val tests = (1..testCount).map { i -> "src/test/kotlin/TestClass$i.kt" }
        val main = (1..mainCount).map { i -> "src/main/kotlin/RegularClass$i.kt" }
        return (tests + main).toSet()
    }

    @Test
    fun `test filter accepts repository with sufficient test files`() = runTest {
        // Setup
        val minTestFiles = 5
        val mockRepoService = createMockRepoService(filePaths = buildProjectPaths(testCount = 10, mainCount = 1))

        val filter = TestFileCountFilter(minTestFiles, mockRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Repository with sufficient test files should be accepted")
    }

    @Test
    fun `test filter accepts repository with exact minimum test files`() = runTest {
        // Setup
        val minTestFiles = 5
        val mockRepoService = createMockRepoService(filePaths = buildProjectPaths(testCount = 5, mainCount = 1))

        val filter = TestFileCountFilter(minTestFiles, mockRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Repository with exact minimum test files should be accepted")
    }

    @Test
    fun `test filter rejects repository with insufficient test files`() = runTest {
        // Setup
        val minTestFiles = 5
        val mockRepoService = createMockRepoService(filePaths = buildProjectPaths(testCount = 3, mainCount = 2))

        val filter = TestFileCountFilter(minTestFiles, mockRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertFalse(result, "Repository with insufficient test files should be rejected")
    }
}

package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class ContainsFileFilterTest : RepositoryFilterTest() {

    @Test
    fun `test filter accepts repository with all required files and at least one optional file`() = runTest {
        // Setup
        val requiredFiles = listOf("pom.xml", "build.gradle")
        val optionalFiles = listOf("README.md", "LICENSE")
        val existingPaths = setOf("pom.xml", "build.gradle", "README.md", "src/main/kotlin/Main.kt")
        val mockRepoService = createMockRepoService(filePaths = existingPaths)

        val filter = ContainsFileFilter(
            containsAllFiles = requiredFiles,
            containsAtLeastOneFiles = optionalFiles,
            repoService = mockRepoService
        )
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Repository with all required files and at least one optional file should be accepted")
    }

    @Test
    fun `test filter accepts repository with all required files and no optional files specified`() = runTest {
        // Setup
        val requiredFiles = listOf("pom.xml", "build.gradle")
        val existingPaths = setOf("pom.xml", "build.gradle", "src/main/kotlin/Main.kt")
        val mockRepoService = createMockRepoService(filePaths = existingPaths)

        val filter = ContainsFileFilter(
            containsAllFiles = requiredFiles,
            containsAtLeastOneFiles = emptyList(),
            repoService = mockRepoService
        )
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Repository with all required files should be accepted when no optional files are specified")
    }

    @Test
    fun `test filter accepts repository with no required files specified and at least one optional file`() = runTest {
        // Setup
        val optionalFiles = listOf("README.md", "LICENSE")
        val existingPaths = setOf("src/main/kotlin/Main.kt", "README.md")
        val mockRepoService = createMockRepoService(filePaths = existingPaths)

        val filter = ContainsFileFilter(
            containsAllFiles = emptyList(),
            containsAtLeastOneFiles = optionalFiles,
            repoService = mockRepoService
        )
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Repository with at least one optional file should be accepted when no required files are specified")
    }

    @Test
    fun `test filter rejects repository missing required files`() = runTest {
        // Setup
        val requiredFiles = listOf("pom.xml", "build.gradle")
        val optionalFiles = listOf("README.md", "LICENSE")
        val existingPaths = setOf("pom.xml", "src/main/kotlin/Main.kt", "README.md") // Missing build.gradle
        val mockRepoService = createMockRepoService(filePaths = existingPaths)

        val filter = ContainsFileFilter(
            containsAllFiles = requiredFiles,
            containsAtLeastOneFiles = optionalFiles,
            repoService = mockRepoService
        )
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertFalse(result, "Repository missing required files should be rejected")
    }

    @Test
    fun `test filter rejects repository missing all optional files`() = runTest {
        // Setup
        val requiredFiles = listOf("pom.xml")
        val optionalFiles = listOf("README.md", "LICENSE")
        val existingPaths = setOf("pom.xml", "src/main/kotlin/Main.kt") // Missing all optional files
        val mockRepoService = createMockRepoService(filePaths = existingPaths)

        val filter = ContainsFileFilter(
            containsAllFiles = requiredFiles,
            containsAtLeastOneFiles = optionalFiles,
            repoService = mockRepoService
        )
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertFalse(result, "Repository missing all optional files should be rejected")
    }
}
package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests for the findMatchingProjectMetadataProvider function.
 *
 * These tests focus on the caching behavior of the function and general functionality.
 */
class FindMatchingProjectMetadataProviderTest {

    private class TestProvider(
        repoService: RepoService,
        val willMatch: Boolean, // Changed from private to public
        val id: String = "provider-${System.nanoTime()}"
    ) : ProjectMetadataProvider(repoService) {
        override val buildSystemCandidateFiles: List<String> =
            if (willMatch) listOf("build.gradle", "libs.versions.toml") else listOf("non-existent-file.txt")

        override fun getVersion(): String = "1.0.0"
        override fun hasDependency(dependency: String): Boolean = true
        override fun hasParentDependency(dependency: String): Boolean = false

        override fun toString(): String = "TestProvider($id, willMatch=$willMatch)"
    }

    private fun createMockRepoService(contentMap: Map<String, String> = emptyMap()): RepoService {
        val mock = mockk<RepoService>()
        val pathSlot = slot<String>()

        coEvery {
            mock.getFileContentAtCommit(any(), any(), any(), capture(pathSlot))
        } answers {
            contentMap[pathSlot.captured]
        }

        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit above.
        coEvery {
            mock.readFiles(any(), any(), any(), any())
        } coAnswers { callOriginal() }

        coEvery { mock.getPathsRecursively(any(), any(), any()) } returns contentMap.keys.toSet()
        coEvery { mock.hasCommit(any(), any(), any()) } returns false
        coEvery { mock.hasMergedIssueResolvingPR(any(), any(), any(), any()) } returns false
        coEvery { mock.listMergedPRs(any(), any(), any(), any()) } returns emptyFlow()

        return mock
    }

    private lateinit var mockRepoService: RepoService


    @BeforeEach
    fun setup() {
        mockRepoService = createMockRepoService(
            mapOf(
                "build.gradle" to "apply plugin: 'java'",
                "pom.xml" to "<project>...</project>",
                "src/main/kotlin/Main.kt" to "fun main() {}"
            )
        )
    }

    @Test
    fun `findMatchingProjectMetadataProvider returns first matching provider`() = runTest {
        val owner = "testOwner"
        val name = "testRepo"
        val commitSha = "testCommitSha"

        val testMockRepoService = createMockRepoService(
            mapOf(
                "build.gradle" to "apply plugin: 'java'",
                "pom.xml" to "<project>...</project>",
                "src/main/kotlin/Main.kt" to "fun main() {}"
            )
        )

        val nonMatchingProvider = TestProvider(testMockRepoService, willMatch = false, id = "non-matching")
        val matchingProvider = TestProvider(testMockRepoService, willMatch = true, id = "matching")

        val providerFactories = listOf<(RepoService) -> ProjectMetadataProvider>(
            { _ -> nonMatchingProvider },
            { _ -> matchingProvider }
        )

        val result = findMatchingProjectMetadataProvider(
            owner = owner,
            name = name,
            commitSha = commitSha,
            providerFactories = providerFactories,
            repoService = testMockRepoService
        )

        assertNotNull(result, "Should return a matching provider")
        assertSame(matchingProvider, result, "Should return the first matching provider")
    }

    @Test
    fun `findMatchingProjectMetadataProvider returns null when no provider matches`() = runTest {
        val owner = "testOwner"
        val name = "testRepo"
        val commitSha = "testCommitSha"

        val testMockRepoService = createMockRepoService(
            contentMap = mapOf("src/main/kotlin/Main.kt" to "fun main() {}")
        )

        val nonMatchingProviders = listOf(
            TestProvider(testMockRepoService, willMatch = false, id = "non-matching-1"),
            TestProvider(testMockRepoService, willMatch = false, id = "non-matching-2")
        )

        val providerFactories: List<(RepoService) -> ProjectMetadataProvider> = nonMatchingProviders.map { provider ->
            { _ -> provider }
        }

        val result = findMatchingProjectMetadataProvider(
            owner = owner,
            name = name,
            commitSha = commitSha,
            providerFactories = providerFactories,
            repoService = testMockRepoService
        )

        assertNull(result, "Should return null when no provider matches")
    }

    @Test
    fun `findMatchingProjectMetadataProvider creates new providers for different repos or commits`() = runTest {
        val owner1 = "testOwner1"
        val name1 = "testRepo1"
        val commitSha1 = "testCommitSha1"

        val owner2 = "testOwner2"
        val name2 = "testRepo2"
        val commitSha2 = "testCommitSha2"

        var factoryCallCount = 0


        val providerFactory: (RepoService) -> ProjectMetadataProvider = { _ ->
            factoryCallCount++
            val provider = TestProvider(mockRepoService, willMatch = true, id = "provider-$factoryCallCount")
            provider
        }

        val providerFactories = listOf(providerFactory)

        val result1 = findMatchingProjectMetadataProvider(
            owner = owner1,
            name = name1,
            commitSha = commitSha1,
            providerFactories = providerFactories,
            repoService = mockRepoService,
        )

        val result2 = findMatchingProjectMetadataProvider(
            owner = owner2,
            name = name2,
            commitSha = commitSha2,
            providerFactories = providerFactories,
            repoService = mockRepoService,
        )

        assertNotNull(result1, "First call should return a provider")
        assertNotNull(result2, "Second call should return a provider")
        assertTrue(result1 !== result2, "Different repos should get different provider instances")
    }

    @Test
    fun `provider does not match null`() = runTest {
        val owner = "testOwner"
        val name = "testRepo"
        val commitSha = "testCommitSha"

        val testMockRepoService = createMockRepoService(mapOf())


        val providerFactories = listOf<(RepoService) -> ProjectMetadataProvider> { repoService ->
            GradleProjectMetadataProvider(repoService)
        }

        val result = findMatchingProjectMetadataProvider(
            owner = owner,
            name = name,
            commitSha = commitSha,
            providerFactories = providerFactories,
            repoService = testMockRepoService
        )

        assertNull(result, "Should not return a matching provider")
    }

    @Test
    fun `provider does not match empty build file`() = runTest {
        val owner = "testOwner"
        val name = "testRepo"
        val commitSha = "testCommitSha"

        val testMockRepoService = createMockRepoService(
            mapOf(
                "build.gradle" to ""
            )
        )


        val providerFactories = listOf<(RepoService) -> ProjectMetadataProvider> { repoService ->
            GradleProjectMetadataProvider(repoService)
        }

        val result = findMatchingProjectMetadataProvider(
            owner = owner,
            name = name,
            commitSha = commitSha,
            providerFactories = providerFactories,
            repoService = testMockRepoService
        )

        assertNull(result, "Should not return a matching provider")
    }
}

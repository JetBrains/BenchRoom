package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.jetbrains.research.benchmark.assistant.vcs.repository.DefaultBranchRef
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
/**
 * Base class for filter tests that provides common functionality
 * for testing RepositoryFilter implementations.
 */
abstract class RepositoryFilterTest {

    /**
     * Creates a mock Repository with default values.
     */
    protected fun createMockRepository(
        name: String = "test-repo",
        owner: String = "test-owner",
        stargazerCount: Int = 100,
        isArchived: Boolean = false,
        url: String = "https://github.com/test-owner/test-repo",
        description: String? = "Test repository",
        defaultBranchOid: String = "main-branch-oid"
    ): Repository {
        return mockk<Repository>().apply {
            every { this@apply.name } returns name
            every { this@apply.owner } returns owner
            every { this@apply.stargazerCount } returns stargazerCount
            every { this@apply.isArchived } returns isArchived
            every { this@apply.url } returns url
            every { this@apply.description } returns description
            every { this@apply.defaultBranchRef } returns DefaultBranchRef("main", defaultBranchOid)
        }
    }

    /**
     * Creates a mock RepoService for testing.
     */
    protected fun createMockRepoService(
        filePaths: Set<String> = emptySet(),
        getFileContent: (String) -> String = { "" },
    ): RepoService {
        val mock = mockk<RepoService>()
        val pathSlot = slot<String>()

        coEvery {
            mock.getFileContentAtCommit(any(), any(), any(), capture(pathSlot))
        } answers {
            getFileContent(pathSlot.captured)
        }

        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit above.
        coEvery {
            mock.readFiles(any(), any(), any(), any())
        } coAnswers { callOriginal() }

        coEvery { mock.getPathsRecursively(any(), any(), any()) } returns filePaths

        return mock
    }

}

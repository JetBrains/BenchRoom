package org.jetbrains.research.benchmark.assistant.vcs.repository

import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache
import kotlin.test.Test

class CachedRepoServiceTest {

    private val mockRepoService = mockk<RepoService>(relaxed = true)
    private val cachedRepoService = CachedRepoService(
        repoServiceDelegate = mockRepoService,
        cache = InMemoryCache(),
    )

    private val owner = "owner"
    private val repo = "repo"
    private val commitSha = "commitSha"
    private val filePath = "filePath"

    @Test
    fun `getFileContentAtCommit returns cached value on subsequent calls`() = runTest {
        repeat(3) { cachedRepoService.getFileContentAtCommit(owner, repo, commitSha, filePath) }
        coVerify(exactly = 1) { mockRepoService.getFileContentAtCommit(owner, repo, commitSha, filePath) }
    }

    @Test
    fun `getFileContentAtCommit with different arguments calls delegate each time`() = runTest {
        cachedRepoService.getFileContentAtCommit(owner, repo, commitSha, filePath)
        cachedRepoService.getFileContentAtCommit(owner, name = "repoName", commitSha, filePath)
        coVerify(exactly = 2) { mockRepoService.getFileContentAtCommit(owner, any(), commitSha, filePath) }
    }

    @Test
    fun `getPathsRecursively returns cached value on subsequent calls`() = runTest {
        repeat(3) { cachedRepoService.getPathsRecursively(owner, repo, commitSha) }
        coVerify(exactly = 1) { mockRepoService.getPathsRecursively(owner, repo, commitSha) }
    }

    @Test
    fun `getPathsRecursively with different arguments calls delegate each time`() = runTest {
        cachedRepoService.getPathsRecursively(owner, repo, commitSha)
        cachedRepoService.getPathsRecursively(owner, repo, commitSha + "1")
        coVerify(exactly = 2) { mockRepoService.getPathsRecursively(owner, repo, any()) }
    }
}
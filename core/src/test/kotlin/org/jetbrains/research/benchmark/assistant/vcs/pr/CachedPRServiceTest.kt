package org.jetbrains.research.benchmark.assistant.vcs.pr

import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache
import kotlin.test.Test

class CachedPRServiceTest {

    private val mockPRService = mockk<PRService>(relaxed = true)
    private val cachedPRService = CachedPRService(
        prServiceDelegate = mockPRService,
        cache = InMemoryCache(),
    )

    private val owner = "owner"
    private val repo = "repo"
    private val pullRequestNumber = 1
    private val prId = PRIdentifier(owner, repo, pullRequestNumber)
    private val differentPrId = PRIdentifier(owner, repoName = "different_repo", pullRequestNumber + 1)

    @Test
    fun `getPRContext returns cached value on subsequent calls`() = runTest {
        repeat(3) { cachedPRService.getPRContext(prId) }
        coVerify(exactly = 1) { mockPRService.getPRContext(prId) }
    }

    @Test
    fun `getPRContext with different arguments calls delegate each time`() = runTest {
        cachedPRService.getPRContext(prId)
        cachedPRService.getPRContext(differentPrId)
        coVerify(exactly = 2) { mockPRService.getPRContext(any()) }
    }

    @Test
    fun `getPRComments returns cached value on subsequent calls`() = runTest {
        repeat(3) { cachedPRService.getPRComments(prId) }
        coVerify(exactly = 1) { mockPRService.getPRComments(prId) }
    }

    @Test
    fun `getPRComments with different arguments calls delegate each time`() = runTest {
        cachedPRService.getPRComments(prId)
        cachedPRService.getPRComments(differentPrId)
        coVerify(exactly = 2) { mockPRService.getPRComments(any()) }
    }

    @Test
    fun `getDiffs returns cached value on subsequent calls`() = runTest {
        repeat(3) { cachedPRService.getDiffs(prId) }
        coVerify(exactly = 1) { mockPRService.getDiffs(prId) }
    }

    @Test
    fun `getDiffs with different arguments calls delegate each time`() = runTest {
        cachedPRService.getDiffs(prId)
        cachedPRService.getDiffs(differentPrId)
        coVerify(exactly = 2) { mockPRService.getDiffs(any()) }
    }
}
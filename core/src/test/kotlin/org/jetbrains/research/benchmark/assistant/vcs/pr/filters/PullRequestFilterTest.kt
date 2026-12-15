package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/**
 * Base class for filter tests that provides common functionality
 * for testing PullRequestFilter implementations.
 */
abstract class PullRequestFilterTest {

    /**
     * Creates a mock PullRequest.
     */
    protected fun createMockPullRequest(): PullRequest {
        return mockk<PullRequest>().apply {
            every { owner } returns "owner"
            every { repo } returns "repo"
            every { number } returns 123
            every { url } returns "https://github.com/owner/repo/pull/123"
            // Mock the logger.debug function directly without creating a Logger instance
            every { logger.debug(any()) } returns Unit
            every { closingIssuesReferences } returns 1
        }
    }

    /**
     * Creates a list of changed files with the specified count.
     */
    protected fun createChangedFiles(changedFilesCount: Int): List<FilePatch> {
        return List(changedFilesCount) { index ->
            FilePatch(
                diff = "",
                oldPath = "file$index.txt",
                newPath = "file$index.txt"
            )
        }
    }

    /**
     * Verifies that debug logging occurs when a PR fails validation.
     */
    protected fun verifyLoggingOnFailure(pr: PullRequest) {
        verify { pr.logger.debug(any()) }
    }
}
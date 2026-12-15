package org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext

import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyIssue
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyComment
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyPullRequestContext
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration

class ClassicalProblemContextGeneratorTest {

    private val generator = ClassicalProblemContextGenerator()
    private val firstCommitDate = Instant.parse("2025-01-20T10:00:00Z")
    private val prContext = dummyPullRequestContext(
        commits = listOf(
            dummyCommit(
                message = "Initial commit",
                committedDate = firstCommitDate
            )
        )
    )

    @Test
    fun `generates a problem statement from a single issue`() = runTest {
        val issue = dummyIssue(title = "Title", body = "Body")
        val context = generator.generateProblemContext(prContext, emptyList(), listOf(issue))

        assertEquals("Title\nBody", context.problemStatement)
    }

    @Test
    fun `generates a problem statement from multiple issues`() = runTest {
        val issue1 = dummyIssue(title = "Title1", body = "Body1")
        val issue2 = dummyIssue(title = "Title2", body = "Body2")
        val context = generator.generateProblemContext(prContext, emptyList(), listOf(issue1, issue2))

        assertEquals("Title1\nBody1\nTitle2\nBody2", context.problemStatement)
    }

    @Test
    fun `generates hints text from issue comments`() = runTest {
        val commentBefore = dummyComment("Comment 1", updatedAt = firstCommitDate.minus(Duration.parse("1h")))
        val commentAfter = dummyComment("Comment 2", updatedAt = firstCommitDate.plus(Duration.parse("1h")))
        val issue = dummyIssue(commentsList = listOf(commentBefore, commentAfter))

        val context = generator.generateProblemContext(prContext, emptyList(), listOf(issue))

        assertEquals("Comment 1", context.hintsText)
    }

    @Test
    fun `generates hints text from PR comments`() = runTest {
        val commentBefore = dummyComment("PR Comment 1", updatedAt = firstCommitDate.minus(Duration.parse("1h")))
        val commentAfter = dummyComment("PR Comment 2", updatedAt = firstCommitDate.plus(Duration.parse("1h")))

        val context = generator.generateProblemContext(prContext, listOf(commentBefore, commentAfter), listOf(dummyIssue()))

        assertEquals("PR Comment 1", context.hintsText)
    }

    @Test
    fun `test Strips issue references correctly`() = runTest {
        val issue = dummyIssue(
            title = "Fixes #123 Issue Title",
            body = "<!-- hidden -->Hello world"
        )
        val context = generator.generateProblemContext(prContext, emptyList(), listOf(issue))
        assertEquals("Issue Title\nHello world", context.problemStatement)
    }

    @Test
    fun `generates a problem statement from a single issue for commit`() = runTest {
        val committedDate = Instant.parse("2025-01-20T10:00:00Z")
        val commit = dummyCommit(committedDate = committedDate)
        val issue = dummyIssue(title = "Title", body = "Body")
        val context = generator.generateProblemContext(commit, listOf(issue))

        assertEquals("Title\nBody", context.problemStatement)
    }

    @Test
    fun `generates hints text from issue comments for commit`() = runTest {
        val committedDate = Instant.parse("2025-01-20T10:00:00Z")
        val commit = dummyCommit(committedDate = committedDate)
        val commentBefore = dummyComment("Comment 1", updatedAt = committedDate.minus(Duration.parse("1h")))
        val commentAfter = dummyComment("Comment 2", updatedAt = committedDate.plus(Duration.parse("1h")))
        val issue = dummyIssue(commentsList = listOf(commentBefore, commentAfter))

        val context = generator.generateProblemContext(commit, listOf(issue))

        assertEquals("Comment 1", context.hintsText)
    }

    @Test
    fun `falls back to PR title and body when no issues are present`() = runTest {
        val pr = dummyPullRequestContext(
            title = "PR Title",
            body = "PR Body",
            commits = listOf(dummyCommit(committedDate = firstCommitDate))
        )
        val context = generator.generateProblemContext(pr, emptyList(), emptyList())

        assertEquals("PR Title\nPR Body", context.problemStatement)
        assertEquals("", context.hintsText)
        assertEquals(emptySet(), context.tags)
    }

    @Test
    fun `falls back to commit message when no issues are present for commit`() = runTest {
        val commit = dummyCommit(message = "Fix: resolve null pointer exception")
        val context = generator.generateProblemContext(commit, emptyList())

        assertEquals("Fix: resolve null pointer exception", context.problemStatement)
        assertEquals("", context.hintsText)
        assertEquals(emptySet(), context.tags)
    }

    @Test
    fun `merges tags from multiple issues and deduplicates`() = runTest {
        val issue1 = dummyIssue(
            title = "Bug issue",
            body = "Bug in feature",
            tags = setOf("bug", "frontend")
        )
        val issue2 = dummyIssue(
            title = "Performance issue",
            body = "Slow performance",
            tags = setOf("performance", "backend", "bug")
        )

        val context = generator.generateProblemContext(prContext, emptyList(), listOf(issue1, issue2))

        assertNotNull(context.tags)
        assertEquals(setOf("bug", "frontend", "performance", "backend"), context.tags)
    }
}
package org.jetbrains.research.benchmark.assistant.quality.gate

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.FakeIssueId
import org.jetbrains.research.benchmark.assistant.testutils.FakeIssueService
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IssueTagsAdditionGateTest {

    @Test
    fun `adds tags from single issue to task`() = runTest {
        val issue = TestDataFactory.dummyIssue(
            id = "123",
            tags = setOf("bug", "high-priority")
        )
        val issueService = FakeIssueService()
        issueService.addIssue(FakeIssueId("test-owner", "test-repo", "123"), issue)
        val gate = IssueTagsAdditionGate(listOf(issueService))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = listOf("123"))
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(setOf("bug", "high-priority"), result.repairedTask.problemContext.tags)
    }

    @Test
    fun `add tags from multiple issues and deduplicates to task `() = runTest {
        val issue1 = TestDataFactory.dummyIssue(
            id = "123",
            tags = setOf("bug", "frontend")
        )
        val issue2 = TestDataFactory.dummyIssue(
            id = "456",
            tags = setOf("bug", "backend")
        )
        val issueService = FakeIssueService()
        issueService.addIssue(FakeIssueId("test-owner", "test-repo", "123"), issue1)
        issueService.addIssue(FakeIssueId("test-owner", "test-repo", "456"), issue2)
        val gate = IssueTagsAdditionGate(listOf(issueService))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = listOf("123", "456"))
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(setOf("bug", "frontend", "backend"), result.repairedTask.problemContext.tags)
    }

    @Test
    fun `returns task unchanged when empty resolving issue IDs list`() = runTest {
        val issueService = FakeIssueService()
        val gate = IssueTagsAdditionGate(listOf(issueService))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = emptyList())
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(task.problemContext.tags, result.repairedTask.problemContext.tags)
    }

    @Test
    fun `handles issue fetch failures gracefully`() = runTest {
        val issueService = FakeIssueService(alwaysThrow = true)
        val gate = IssueTagsAdditionGate(listOf(issueService))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = listOf("123"))
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(null, result.repairedTask.problemContext.tags)
    }

    @Test
    fun `handles partial issue fetch failures`() = runTest {
        val issue1 = TestDataFactory.dummyIssue(
            id = "123",
            tags = setOf("bug", "frontend")
        )
        // Issue 456 is not in the map, so it will throw
        val issueService = FakeIssueService()
        issueService.addIssue(FakeIssueId("test-owner", "test-repo", "123"), issue1)
        val gate = IssueTagsAdditionGate(listOf(issueService))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = listOf("123", "456"))
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(setOf("bug", "frontend"), result.repairedTask.problemContext.tags)
    }

    @Test
    fun `falls back to second service when first service fails`() = runTest {
        val issue = TestDataFactory.dummyIssue(
            id = "123",
            tags = setOf("bug", "critical")
        )
        val failingService = FakeIssueService(alwaysThrow = true)
        val workingService = FakeIssueService()
        workingService.addIssue(FakeIssueId("test-owner", "test-repo", "123"), issue)

        val gate = IssueTagsAdditionGate(listOf(failingService, workingService))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = listOf("123"))
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(setOf("bug", "critical"), result.repairedTask.problemContext.tags)
    }

    @Test
    fun `fetches issues from different services`() = runTest {
        val issue1 = TestDataFactory.dummyIssue(
            id = "123",
            tags = setOf("bug", "frontend")
        )
        val issue2 = TestDataFactory.dummyIssue(
            id = "456",
            tags = setOf("enhancement", "backend")
        )

        val service1 = FakeIssueService()
        service1.addIssue(FakeIssueId("test-owner", "test-repo", "123"), issue1)

        val service2 = FakeIssueService()
        service2.addIssue(FakeIssueId("test-owner", "test-repo", "456"), issue2)

        val gate = IssueTagsAdditionGate(listOf(service1, service2))
        val task = TestDataFactory.dummySWETask(
            owner = "test-owner",
            repo = "test-repo",
            codeChange = TestDataFactory.dummyCodeChange(resolvingIssueIds = listOf("123", "456"))
        )

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(setOf("bug", "frontend", "enhancement", "backend"), result.repairedTask.problemContext.tags)
    }
}

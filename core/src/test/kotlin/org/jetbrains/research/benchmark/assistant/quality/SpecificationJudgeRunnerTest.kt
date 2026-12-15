package org.jetbrains.research.benchmark.assistant.quality

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummySWETask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpecificationJudgeRunnerTest {

    private class FlakyJudge(
        private val failCount: Int,
        private val successResult: TaskProblemSeverity = TaskProblemSeverity.LOW
    ) : AIJudge<PatchesAndProblemStatement, TaskProblemSeverity> {
        override val id = "flaky"
        private var callCount = 0

        override suspend fun evaluate(input: PatchesAndProblemStatement): TaskProblemSeverity {
            if (callCount++ < failCount) throw RuntimeException("Intentional failure")
            return successResult
        }
    }

    private class ConstantJudge(
        private val result: TaskProblemSeverity
    ) : AIJudge<PatchesAndProblemStatement, TaskProblemSeverity> {
        override val id = "constant"
        override suspend fun evaluate(input: PatchesAndProblemStatement) = result
    }

    @Test
    fun `runWithRetry succeeds after initial failures`() = runTest {
        val judge = FlakyJudge(failCount = 2, successResult = TaskProblemSeverity.LOW)
        val input = PatchesAndProblemStatement("patch", "testPatch", "statement")
        val result = runWithRetry(judge, input, maxRetries = 3)
        assertEquals(TaskProblemSeverity.LOW, result)
    }

    @Test
    fun `runWithRetry returns null when all retries exhausted`() = runTest {
        val judge = FlakyJudge(failCount = 5)
        val input = PatchesAndProblemStatement("patch", "testPatch", "statement")
        val result = runWithRetry(judge, input, maxRetries = 3)
        assertNull(result)
    }

    @Test
    fun `runBatch returns correct results map`() = runTest {
        val judge = ConstantJudge(TaskProblemSeverity.MEDIUM)
        val tasks = listOf(
            dummySWETask("owner", "repo", "1"),
            dummySWETask("owner", "repo", "2"),
        )
        val results = runBatch(judge, tasks, maxConcurrency = 2, maxRetries = 1)
        assertEquals(2, results.size)
        assertEquals(TaskProblemSeverity.MEDIUM, results["owner_repo_1"])
        assertEquals(TaskProblemSeverity.MEDIUM, results["owner_repo_2"])
    }

    @Test
    fun `runBatch filters out tasks where all retries fail`() = runTest {
        val judge = FlakyJudge(failCount = 5)
        val tasks = listOf(dummySWETask("owner", "repo", "1"))
        val results = runBatch(judge, tasks, maxConcurrency = 1, maxRetries = 3)
        assertTrue(results.isEmpty())
    }

    @Test
    fun `combined results merge underspecification and overspecification`() {
        val underspecification = mapOf(
            "task1" to TaskProblemSeverity.LOW,
            "task2" to TaskProblemSeverity.HIGH,
            "task3" to TaskProblemSeverity.NONE
        )
        val overspecification = mapOf(
            "task1" to TaskProblemSeverity.MEDIUM,
            "task2" to TaskProblemSeverity.NONE,
        )
        val combined = combineSpecificationResults(underspecification, overspecification)
        assertEquals(2, combined.size)
        assertEquals(SpecificationJudgeResult(TaskProblemSeverity.LOW, TaskProblemSeverity.MEDIUM), combined["task1"])
        assertEquals(SpecificationJudgeResult(TaskProblemSeverity.HIGH, TaskProblemSeverity.NONE), combined["task2"])
        assertNull(combined["task3"])
    }
}

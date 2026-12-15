package org.jetbrains.research.benchmark.assistant.quality

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import kotlin.test.Test
import kotlin.test.assertEquals

class TaskUnderspecificationAIJudgeTest {

    val patchesAndProblemStatement = TestDataFactory.dummySWETask().patchesAndProblemStatement

    @Test
    fun `composite AI judge returns one result for one judge`() = runTest {
        val judge = CompositeTaskUnderspecificationAIJudge(
            delegates = listOf(
                FakeJudge(TaskProblemSeverity.LOW)
            )
        )
        assertEquals(TaskProblemSeverity.LOW, judge.evaluate(patchesAndProblemStatement))
    }

    @Test
    fun `composite AI judge returns lowest result for tie`() = runTest {
        val judge = CompositeTaskUnderspecificationAIJudge(
            delegates = listOf(
                FakeJudge(TaskProblemSeverity.LOW),
                FakeJudge(TaskProblemSeverity.HIGH)
            )
        )
        assertEquals(TaskProblemSeverity.LOW, judge.evaluate(patchesAndProblemStatement))
    }

    @Test
    fun `composite AI judge returns lowest result for tie in any order`() = runTest {
        val judge = CompositeTaskUnderspecificationAIJudge(
            delegates = listOf(
                FakeJudge(TaskProblemSeverity.HIGH),
                FakeJudge(TaskProblemSeverity.LOW)
            )
        )
        assertEquals(TaskProblemSeverity.LOW, judge.evaluate(patchesAndProblemStatement))
    }

    @Test
    fun `composite AI judge returns lowest that is tied`() = runTest {
        val judge = CompositeTaskUnderspecificationAIJudge(
            delegates = listOf(
                FakeJudge(TaskProblemSeverity.LOW),
                FakeJudge(TaskProblemSeverity.HIGH),
                FakeJudge(TaskProblemSeverity.MEDIUM),
                FakeJudge(TaskProblemSeverity.MEDIUM),
                FakeJudge(TaskProblemSeverity.HIGH)
            )
        )
        assertEquals(TaskProblemSeverity.MEDIUM, judge.evaluate(patchesAndProblemStatement))
    }


    private class FakeJudge(
        val result: TaskProblemSeverity
    ) : AIJudge<PatchesAndProblemStatement, TaskProblemSeverity> {
        override val id: String = "fake_judge"
        override suspend fun evaluate(input: PatchesAndProblemStatement) = result

    }
}
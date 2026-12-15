package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

class CostTrackingPromptExecutorTest {

    private val model = BenchRoomModels.GPT5_4.llModel

    @Test
    fun `execute passes through the delegate response`() = runTest {
        val executor = CostTrackingPromptExecutor(FakeCostReportingExecutor())

        val result = executor.execute(emptyPrompt(), model, emptyList())

        assertEquals("ok", (result.single() as Message.Assistant).content)
    }

    @Test
    fun `cost reports the cost of the underlying executor`() = runTest {
        val delegate = FakeCostReportingExecutor()
        val executor = CostTrackingPromptExecutor(delegate)

        executor.execute(emptyPrompt(), model, emptyList())
        executor.execute(emptyPrompt(), model, emptyList())

        assertEquals(delegate.cost(), executor.cost())
    }

    private fun emptyPrompt(): Prompt = prompt(id = "test") {}

    /**
     * Fake that reports monotonically increasing token usage.
     */
    private class FakeCostReportingExecutor : CostReportingPromptExecutor() {
        private var calls = 0

        override suspend fun cost(): CostSnapshot = CostSnapshot.TokenUsage(
            byModel = mapOf(
                "test" to ModelTokenUsage(
                    calls = calls,
                    inputTokens = calls.toLong(),
                    outputTokens = 0,
                )
            ),
        )

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): List<Message.Response> {
            calls++
            return listOf(Message.Assistant(content = "ok", metaInfo = ResponseMetaInfo.create(Clock.System)))
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Flow<StreamFrame> = flowOf(StreamFrame.TextDelta("ok"))

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException("moderation not used in this test")

        override fun close() {}
    }
}

package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import kotlin.time.Clock

class ExecutionUtilsTest {

    @Test
    fun `tests failing after code patch message does not call errored suites not run`() {
        val suite = { result: TestOutput -> TestExecutionResult.Suite("s-$result", "cmd", result) }
        val comments = RejectionReason
            .TestsFailingAfterCodePatch(listOf(suite(TestOutput.FAILING), suite(TestOutput.ERROR), suite(TestOutput.UNKNOWN))).comments

        assertTrue(comments.contains("Ran and failed: [Suite(name=s-FAILING"))
        assertTrue(comments.contains("Ran and errored: [Suite(name=s-ERROR"))
        assertTrue(comments.contains("Did not run or output could not be classified: [Suite(name=s-UNKNOWN"))
        assertFalse(comments.substringAfter("Did not run or output could not be classified").contains("s-ERROR"))
    }

    @Serializable
    data class TestStructure(val name: String, val age: Int)

    private val maxRetries = 3
    private val maxFixingAttempts = 1

    private suspend fun runStructuredZeroShotAgentTest(executor: PromptExecutor): TestStructure? {
        return runStructuredZeroShotAgent<TestStructure>(
            handler = {},
            agentName = "Test Agent",
            prompt = prompt("Test Agent") {
                system("Test Prompt")
            },
            model = originalModel,
            fixingModel = fixingModel,
            agentInput = "Test input",
            executor = executor,
            maxRetries = maxRetries,
            maxFixingAttempts = maxFixingAttempts,
        )
    }

    private suspend fun runStructuredZeroShotAgentAnthropicTest(executor: PromptExecutor): TestStructure? {
        return runStructuredZeroShotAgent<TestStructure>(
            handler = {},
            agentName = "Test Agent",
            prompt = prompt("Test Agent") {
                system("Test Prompt")
            },
            model = anthropicModel,
            fixingModel = fixingModel,
            agentInput = "Test input",
            executor = executor,
            maxRetries = maxRetries,
            maxFixingAttempts = maxFixingAttempts,
        )
    }

    @Test
    fun `test returns successfully if the first response is parseable`() = runTest {
        val executor = spyk(
            MockExecutor(
                originalModelUnsuccessfulAttempts = 0,
                fixingModelUnsuccessfulAttempts = 0,
            )
        )
        val output = runStructuredZeroShotAgentTest(executor)
        coVerify(exactly = 1) { executor.execute(any(), originalModel, any()) }
        coVerify(exactly = 0) { executor.execute(any(), fixingModel, any())  }
        assertEquals(sampleTestStructure, output)
    }

    @Test
    fun `test returns null if reached max retries`() = runTest {
        val executor = spyk(
            MockExecutor(
                originalModelUnsuccessfulAttempts = Integer.MAX_VALUE,
                fixingModelUnsuccessfulAttempts = Integer.MAX_VALUE,
            )
        )
        val output = runStructuredZeroShotAgentTest(executor)
        coVerify(exactly = maxRetries) { executor.execute(any(), originalModel, any()) }
        assertNull(output)
    }

    @Test
    fun `test retries with the original model if the fixing model fails`() = runTest {
        val executor = spyk(
            MockExecutor(
                originalModelUnsuccessfulAttempts = 1,
                fixingModelUnsuccessfulAttempts = Integer.MAX_VALUE,
            )
        )
        val output = runStructuredZeroShotAgentTest(executor)
        coVerify(exactly = 2) { executor.execute(any(), originalModel, any()) }
        assertEquals(sampleTestStructure, output)
    }

    @Test
    fun `test doesn't retry if the parsing error is fixed by fixing model`() = runTest {
        val executor = spyk(
            MockExecutor(
                originalModelUnsuccessfulAttempts = 1,
                fixingModelUnsuccessfulAttempts = 0,
            )
        )
        val output = runStructuredZeroShotAgentTest(executor)
        coVerify(exactly = 1) { executor.execute(any(), originalModel, any()) }
        coVerify(exactly = 1) { executor.execute(any(), fixingModel, any())  }
        assertEquals(sampleTestStructure, output)
    }

    @Test
    fun `test dispatches to Anthropic path and returns successfully`() = runTest {
        val executor = spyk(
            MockExecutor(
                mainModel = anthropicModel,
                originalModelUnsuccessfulAttempts = 0,
                fixingModelUnsuccessfulAttempts = 0,
            )
        )
        val output = runStructuredZeroShotAgentAnthropicTest(executor)
        coVerify(atLeast = 1) { executor.execute(any(), anthropicModel, any()) }
        assertEquals(sampleTestStructure, output)
    }

    @Test
    fun `test Anthropic path returns null after max retries`() = runTest {
        val executor = spyk(
            MockExecutor(
                mainModel = anthropicModel,
                originalModelUnsuccessfulAttempts = Integer.MAX_VALUE,
                fixingModelUnsuccessfulAttempts = Integer.MAX_VALUE,
            )
        )
        val output = runStructuredZeroShotAgentAnthropicTest(executor)
        assertNull(output)
    }

    @Test
    fun `a rejected credential reaches the caller instead of being retried`() = runTest {
        val executor = spyk(RejectingExecutor())

        assertFailsWith<CredentialRejectedException> { runStructuredZeroShotAgentTest(executor) }

        coVerify(exactly = 1) { executor.execute(any(), any(), any()) }
    }

    open class RejectingExecutor : PromptExecutor() {
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): List<Message.Response> =
            throw CredentialRejectedException("The provider rejected the access token")

        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> =
            throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException()

        override fun close() {}
    }

    class MockExecutor(
        private val mainModel: LLModel = originalModel,
        private val originalModelUnsuccessfulAttempts: Int,
        private val fixingModelUnsuccessfulAttempts: Int,
    ) : PromptExecutor() {
        private var originalModelAttemptsCount = 0
        private var fixingModelAttemptsCount = 0

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>
        ): List<Message.Response> {
            val response = when (model) {
                mainModel -> {
                    originalModelAttemptsCount++
                    if (originalModelAttemptsCount > originalModelUnsuccessfulAttempts) {
                        parseableResponse
                    } else {
                        notParseableResponse
                    }
                }

                fixingModel -> {
                    fixingModelAttemptsCount++
                    if (fixingModelAttemptsCount > fixingModelUnsuccessfulAttempts) {
                        parseableResponse
                    } else {
                        notParseableResponse
                    }
                }

                else -> throw IllegalArgumentException("Unknown model")
            }
            val metaInfo = ResponseMetaInfo.create(Clock.System)
            return listOf(Message.Assistant(response, metaInfo))
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>
        ): Flow<StreamFrame> {
            throw UnsupportedOperationException()
        }

        override suspend fun moderate(
            prompt: Prompt,
            model: LLModel
        ): ModerationResult {
            throw UnsupportedOperationException()
        }

        override fun close() {
            // No-op
        }
    }

    companion object {
        private val originalModel = mockk<LLModel>(relaxed = true) {
            every { id } returns "openai-gpt-4"
        }
        private val anthropicModel = mockk<LLModel>(relaxed = true) {
            every { id } returns "anthropic-claude-3"
        }
        private val fixingModel = mockk<LLModel>(relaxed = true) {
            every { id } returns "openai-gpt-4-mini"
        }

        private val sampleTestStructure = TestStructure("John Doe", 30)
        private val parseableResponse = Json.encodeToString(sampleTestStructure)
        private val notParseableResponse = "Not a valid JSON"
    }
}
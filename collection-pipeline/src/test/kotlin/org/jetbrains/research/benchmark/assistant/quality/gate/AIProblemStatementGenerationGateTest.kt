package org.jetbrains.research.benchmark.assistant.quality.gate

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext.ProblemHint
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock

class AIProblemStatementGenerationGateTest {

    private val generatedStatement = "Fix null pointer exception in user registration flow"

    private val alwaysSucceedExecutor = object : PromptExecutor() {
        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>
        ): List<Message.Response> {
            val json = Json.encodeToString(ProblemHint(generatedStatement))
            return listOf(Message.Assistant(json, ResponseMetaInfo.create(Clock.System)))
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>
        ): Flow<StreamFrame> = throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException()

        override fun close() {
            // No-op
        }
    }

    private fun taskWithGitHubUrl(
        codePatch: String = "",
        testPatch: String = "",
        problemStatement: String = "Original statement"
    ): SWETask = TestDataFactory.dummySWETask(
        repository = SWETask.Repository(
            owner = "owner",
            name = "repo",
            commit = "abc123",
            version = "1",
            url = "https://github.com/owner/repo"
        ),
        codeChange = TestDataFactory.dummyCodeChange(
            codePatch = codePatch,
            testPatch = testPatch
        ),
        problemContext = SWETask.ProblemContext(
            problemStatement = problemStatement,
            hintsText = "some hint"
        )
    )

    @Test
    fun `rejects task with null repository url`() = runTest {
        val gate = AIProblemStatementGenerationGate(handler = {}, executor = alwaysSucceedExecutor)
        val task = TestDataFactory.dummySWETask()

        val result = gate.checkAndReturnRepairedTask(task)

        assertFalse(result.isSatisfied)
        assertEquals(task, result.repairedTask)
    }

    @Test
    fun `updates problem statement when AI returns valid response`() = runTest {
        val gate = AIProblemStatementGenerationGate(handler = {}, executor = alwaysSucceedExecutor)
        val task = taskWithGitHubUrl()

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(generatedStatement, result.repairedTask.problemContext.problemStatement)
    }

    @Test
    fun `adds AI generated tag to the task`() = runTest {
        val gate = AIProblemStatementGenerationGate(handler = {}, executor = alwaysSucceedExecutor)
        val task = taskWithGitHubUrl()

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(
            result.repairedTask.problemContext.tags?.any { it.startsWith("problem-statement-generated-by-") },
            true,
            "Expected tag 'problem-statement-generated-by-*' in ${result.repairedTask.problemContext.tags}"
        )
    }

    @Test
    fun `preserves other task fields after generation`() = runTest {
        val gate = AIProblemStatementGenerationGate(handler = {}, executor = alwaysSucceedExecutor)
        val task = taskWithGitHubUrl()

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        val repaired = result.repairedTask
        assertEquals(task.instanceId, repaired.instanceId)
        assertEquals(task.repository, repaired.repository)
        assertEquals(task.codeChange, repaired.codeChange)
        assertEquals(task.tests, repaired.tests)
    }

    @Test
    fun `preserves hints text from original problem context`() = runTest {
        val gate = AIProblemStatementGenerationGate(handler = {}, executor = alwaysSucceedExecutor)
        val task = taskWithGitHubUrl(problemStatement = "Old statement")

        val result = gate.checkAndReturnRepairedTask(task)

        assertTrue(result.isSatisfied)
        assertEquals(task.problemContext.hintsText, result.repairedTask.problemContext.hintsText)
    }
}

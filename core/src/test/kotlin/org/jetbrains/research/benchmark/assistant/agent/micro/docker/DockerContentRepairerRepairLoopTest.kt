package org.jetbrains.research.benchmark.assistant.agent.micro.docker

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.docker.content.InvalidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidatedDockerfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DockerContentRepairerRepairLoopTest {

    @Test
    fun `repairLoop repairs successfully on first attempt`() = runTest {
        val repairer = fakeRepairer(
            repairResults = listOf(ContentRepairerResult(canBeRepaired = true, repairedInitScript = "fixed-script"))
        )

        val result = repairer.repairLoop(
            initial = InvalidDockerfile("broken-dockerfile", listOf("build failed")),
            executedCommands = listOf("cmd1"),
            regenerate = { initScript ->
                assertEquals("fixed-script", initScript)
                "regenerated-dockerfile"
            },
            revalidate = { content ->
                assertEquals("regenerated-dockerfile", content)
                ValidDockerfile(content)
            },
        )

        assertEquals("regenerated-dockerfile", result.content)
        assertIs<ValidDockerfile>(result)
    }

    @Test
    fun `repairLoop stops when repair says canBeRepaired is false`() = runTest {
        val repairer = fakeRepairer(
            repairResults = listOf(ContentRepairerResult(canBeRepaired = false, repairedInitScript = ""))
        )

        val result = repairer.repairLoop(
            initial = InvalidDockerfile("broken-dockerfile", listOf("build failed")),
            executedCommands = emptyList(),
            regenerate = { error("should not be called") },
            revalidate = { error("should not be called") },
        )

        assertEquals("broken-dockerfile", result.content)
        assertIs<InvalidDockerfile>(result)
    }

    @Test
    fun `repairLoop retries until maxRepairAttempts is exhausted`() = runTest {
        var repairCallCount = 0
        val repairer = fakeRepairer(
            repairResults = List(3) {
                ContentRepairerResult(canBeRepaired = true, repairedInitScript = "script-${it + 1}")
            },
            onRepairCalled = { repairCallCount++ },
        )

        var regenerateCount = 0
        val result = repairer.repairLoop(
            initial = InvalidDockerfile("broken", listOf("fail")),
            executedCommands = emptyList(),
            regenerate = { "regenerated-${++regenerateCount}" },
            revalidate = { content -> InvalidDockerfile(content, listOf("still failing")) },
        )

        assertEquals(3, repairCallCount)
        assertEquals(3, regenerateCount)
        assertIs<InvalidDockerfile>(result)
        assertEquals("regenerated-3", result.content)
    }

    @Test
    fun `repairLoop succeeds on second attempt after first repair still fails validation`() = runTest {
        val repairer = fakeRepairer(
            repairResults = listOf(
                ContentRepairerResult(canBeRepaired = true, repairedInitScript = "attempt-1"),
                ContentRepairerResult(canBeRepaired = true, repairedInitScript = "attempt-2"),
            ),
        )

        var validateCallCount = 0
        val result = repairer.repairLoop(
            initial = InvalidDockerfile("broken", listOf("initial failure")),
            executedCommands = emptyList(),
            regenerate = { "regenerated-$it" },
            revalidate = { content ->
                validateCallCount++
                if (validateCallCount == 2) ValidDockerfile(content)
                else InvalidDockerfile(content, listOf("still broken"))
            },
        )

        assertIs<ValidDockerfile>(result)
        assertEquals("regenerated-attempt-2", result.content)
    }

    @Test
    fun `repairLoop with zero maxRepairAttempts returns initial state`() = runTest {
        val repairer = fakeRepairer(maxRepairAttempts = 0)

        val result = repairer.repairLoop(
            initial = InvalidDockerfile("broken", listOf("fail")),
            executedCommands = emptyList(),
            regenerate = { error("should not be called") },
            revalidate = { error("should not be called") },
        )

        assertEquals("broken", result.content)
        assertIs<InvalidDockerfile>(result)
    }

    private fun fakeRepairer(
        repairResults: List<ContentRepairerResult> = emptyList(),
        onRepairCalled: () -> Unit = {},
        maxRepairAttempts: Int = 3,
    ): DockerContentRepairer {
        val results = repairResults.toMutableList()
        return object : DockerContentRepairer(
            handler = {},
            executor = NoOpPromptExecutor,
            maxRepairAttempts = maxRepairAttempts,
        ) {
            override suspend fun repair(
                dockerFileContent: String,
                validationLogs: List<String>,
                executedCommands: List<String>,
            ): ContentRepairerResult {
                onRepairCalled()
                return results.removeFirst()
            }
        }
    }
}

private object NoOpPromptExecutor : PromptExecutor() {
    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): List<Message.Response> {
        throw UnsupportedOperationException()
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

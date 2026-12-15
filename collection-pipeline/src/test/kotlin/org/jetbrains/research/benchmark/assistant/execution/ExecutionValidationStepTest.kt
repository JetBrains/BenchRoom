package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.RemoteValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.MAX_ATTEMPTS
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsCollector
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.client.ClaimResult
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toTaskInstance
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Execution validation on local file slots, and on a remote run's storage, with the agent standing in for the LLM.
 */
class ExecutionValidationStepTest : StageStepsTestBase() {
    @Test
    fun `execution validation queues the accepted task for Dockerfile validation and leaves it RUNNING until Dockerfile validation writes it`() = runTest {
        queueTask()

        runExecutionValidation()

        assertEquals(TaskStatus.RUNNING, taskInstances().single().status)
        val queued = executionValidated().single()
        assertEquals(TaskStatus.PENDING, queued.status)
        assertEquals(FAIL_TO_PASS, queued.value.report.failToPass)
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH), "Acceptance is recorded once the image bake has written the task")
        assertTrue(storage.readSavedTasks().isEmpty())
        assertTrue(completed.isEmpty(), "A task is reported once, when the image bake finishes it")
        assertEquals(0, stats.snapshot().attempted)
    }

    @Test
    fun `execution validation returns its task only while Dockerfile validation doesn't hold it yet`() = runTest {
        queueTask()
        val statsWriteFails = object : ExecutionStatsCollector by stats {
            override suspend fun recordElapsed(stage: ValidationStage, elapsedMs: Long) = throw IOException("Stats file is not writable")
        }

        assertFailsWith<IOException> { runExecutionValidation(statsCollector = statsWriteFails) }

        assertEquals(TaskStatus.PENDING, taskInstances().single().status)
        assertTrue(executionValidated().isEmpty(), "The task must not be both back in the queue and with Dockerfile validation")
    }

    @Test
    fun `execution validation cancelled while handing the task over leaves it with Dockerfile validation only`() = runTest {
        queueTask()
        val handedOver = CompletableDeferred<Unit>()
        val slowAfterWriting = object : ValidationStorage by validation {
            override suspend fun moveToDockerfileValidation(validated: ExecutionValidatedTask) {
                validation.moveToDockerfileValidation(validated)
                // The file is written; the cancellation arrives before the call returns, as from a storage dispatcher.
                handedOver.complete(Unit)
                delay(1.seconds)
            }
        }

        val executionValidation = launch { runExecutionValidation(validationStorage = slowAfterWriting) }
        handedOver.await()
        executionValidation.cancelAndJoin()

        assertEquals(TaskStatus.RUNNING, taskInstances().single().status, "Execution validation must not take the task back")
        assertEquals(1, executionValidated().size)
    }

    @Test
    fun `execution validation returns its task to the queue when queueing it for Dockerfile validation fails`() = runTest {
        queueTask()

        assertFailsWith<IOException> { runExecutionValidation(validationStorage = failingToQueue(StageDataSlot.EXECUTION_VALIDATED)) }

        assertEquals(TaskStatus.PENDING, taskInstances().single().status)
        assertEquals(0, taskInstances().single().attempt)
    }

    @Test
    fun `execution validation fails a task once its attempts are used up`() = runTest {
        queueTask()

        runExecutionValidation(FakeAgent(error = IllegalStateException("the execution validation container did not start")))

        val failed = taskInstances().single()
        assertEquals(TaskStatus.FAILED, failed.status)
        assertEquals(MAX_ATTEMPTS, failed.attempt)
        assertTrue(executionValidated().isEmpty())
        assertEquals(listOf(false), completed.map { it.success })
        assertCountedOnceInStats(accepted = false)
    }

    @Test
    fun `a task an earlier run rejected is validated again`() = runTest {
        memory.saveStatus(
            ExecutionValidationMemoryStatus.Rejected(taskInstanceId = INSTANCE_ID, validationStrategy = ValidationStrategy.SWE_BENCH, comment = "No tests found")
        )
        queueTask()
        val agent = FakeAgent()

        runExecutionValidation(agent)

        assertEquals(1, agent.calls, "A rejection is never reused")
        assertEquals(1, executionValidated().size)
    }

    @Test
    fun `a task accepted before under the same strategy is completed with the remembered results, without the agent`() = runTest {
        memory.saveStatus(rememberedAcceptance(ValidationStrategy.SWE_BENCH))
        queueTask()
        val agent = FakeAgent()

        runExecutionValidation(agent)

        assertEquals(0, agent.calls)
        assertTrue(executionValidated().isEmpty(), "A reused task skips Dockerfile validation and the image bake")
        assertEquals(TaskStatus.SUCCESS, taskInstances().single().status)
        val saved = storage.readSavedTasks().single()
        assertEquals(REMEMBERED_FAIL_TO_PASS, saved.tests.failToPass)
        assertEquals("remembered dockerfile", saved.repository.environment?.dockerFileContent)
        assertEquals("registry/remembered:latest", saved.repository.environment?.imageUrl)
        assertEquals("https://github.com/owner/repo.git", saved.repository.url, "The clone URL is picked as validation would")
        assertEquals(listOf(TaskExecutionValidationResult(INSTANCE_ID, success = true)), completed)
        assertCountedOnceInStats(accepted = true)
    }

    @Test
    fun `a task accepted under another strategy is validated again`() = runTest {
        memory.saveStatus(rememberedAcceptance(ValidationStrategy.BUILDABLE_CHECK))
        queueTask()
        val agent = FakeAgent()

        runExecutionValidation(agent)

        assertEquals(1, agent.calls)
        assertEquals(1, executionValidated().size)
    }

    @Test
    fun `a task accepted before is validated again when the run does not reuse existing tasks`() = runTest {
        memory.saveStatus(rememberedAcceptance(ValidationStrategy.SWE_BENCH))
        queueTask()
        val agent = FakeAgent()

        runExecutionValidation(agent, reuseAcceptedTasks = false)

        assertEquals(1, agent.calls)
        assertEquals(1, executionValidated().size)
    }

    @Test
    fun `a later rejection does not replace a remembered acceptance`() = runTest {
        val acceptance = rememberedAcceptance(ValidationStrategy.SWE_BENCH)
        memory.saveStatus(acceptance)
        queueTask()

        runExecutionValidation(FakeAgent(rejection = RejectionReason.NoTestsFound), reuseAcceptedTasks = false)

        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        assertEquals(acceptance, memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `a rejected task fails with the strategy it was validated with and its reason`() = runTest {
        queueTask()
        val recording = OutcomeRecordingStorage(validation)

        runExecutionValidation(
            FakeAgent(rejection = RejectionReason.NoTestsFound),
            validationStorage = recording,
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK,
        )

        val outcome = assertIs<ExecutionValidationMemoryStatus.Rejected>(recording.outcomes.single())
        assertEquals(ValidationStrategy.BUILDABLE_CHECK, outcome.validationStrategy)
        assertEquals(RejectionReason.NoTestsFound.comments, outcome.comment)
        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        assertCountedOnceInStats(accepted = false)
    }

    @Test
    fun `a failed outcome write returns the task to PENDING without spending an attempt and is rethrown`() = runTest {
        queueTask()
        val failingStorage = object : ValidationStorage by validation {
            override suspend fun reject(stage: ValidationStage, task: SWETaskBuilder, rejection: ExecutionValidationMemoryStatus.Rejected) =
                throw IOException("orchestrator unreachable")
        }

        assertFailsWith<IOException> { runExecutionValidation(FakeAgent(rejection = RejectionReason.NoTestsFound), validationStorage = failingStorage) }

        assertEquals(TaskStatus.PENDING, taskInstances().single().status)
        assertEquals(0, taskInstances().single().attempt)
    }

    @Test
    fun `a status write of execution validation's own task that never goes through stops the run and tries to return the task`() = runTest {
        val orchestratorClient = mockk<OrchestratorHttpClient>()
        coEvery { orchestratorClient.getPipelineRun(RUN) } returns PIPELINE_RUN
        coEvery { orchestratorClient.claimNextTaskInstance("batch", ValidationStage.EXECUTION_VALIDATION) } returnsMany listOf(
            ClaimResult.Claimed(SearchItem(taskBuilder(CHANGE_ID)).toTaskInstance()),
            ClaimResult.NoPendingTasks,
        )
        val statusWrites = mutableListOf<Pair<TaskStatus, Int?>>()
        coEvery { orchestratorClient.updateTaskInstanceStatus(COLLECTION, INSTANCE_ID, CLAIMED_BATCH, any(), any()) } answers {
            statusWrites += arg<TaskStatus>(3) to arg<Int?>(4)
            throw IOException("Orchestrator unreachable")
        }
        val remoteQueue = RemoteValidationStorage(batchId = "batch", pipelineRunId = RUN, orchestratorClient = orchestratorClient)

        assertFailsWith<IOException> {
            runExecutionValidation(
                // An unexpected error: execution validation records a retry on its own task, which is the write that fails.
                agent = FakeAgent(error = IllegalStateException("the execution validation container did not start")),
                validationStorage = remoteQueue,
            )
        }

        assertEquals(TaskStatus.PENDING to null, statusWrites.last(), "The claim guard did not try to return the task")
        assertTrue(completed.isEmpty())
    }

    @Test
    fun `a rerun after Dockerfile validation passed but the image bake never finished validates the task again`() = runTest {
        queueTask()
        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))
        val agent = FakeAgent()
        queueTask()

        runExecutionValidation(agent)

        assertEquals(1, agent.calls, "Memory only skips a task that is already in the dataset")
    }
}

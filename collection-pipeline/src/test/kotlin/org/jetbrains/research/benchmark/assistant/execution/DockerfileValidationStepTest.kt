package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.search.stage.storage.MAX_ATTEMPTS
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.content.InvalidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManager
import org.jetbrains.research.benchmark.assistant.docker.content.ValidatedDockerfile
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService

/**
 * Dockerfile validation on local file slots, with the content manager standing in for Docker.
 */
class DockerfileValidationStepTest : StageStepsTestBase() {
    @Test
    fun `a completion callback that fails does not put a finished task back in the queue`() = runTest {
        queueTask()
        runExecutionValidation()

        assertFailsWith<IOException> {
            runDockerfileValidation(
                FakeDockerContentManager(InvalidDockerfile("dockerfile", logs = listOf("F2P passed before the fix"))),
                onValidationComplete = { throw IOException("Publishing failed") },
            )
        }

        assertEquals(TaskStatus.FAILED, executionValidated().single().status)
    }

    @Test
    fun `Dockerfile validation queues the validated task for the image bake without writing the dataset`() = runTest {
        queueTask()
        runExecutionValidation()

        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("validated dockerfile")))

        val queued = dockerfileValidated().single()
        assertEquals(TaskStatus.PENDING, queued.status)
        assertEquals("validated dockerfile", queued.value.task.repository.environment?.dockerFileContent)
        assertEquals(FAIL_TO_PASS, queued.value.task.tests.failToPass)
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH), "Acceptance is recorded once the image bake has written the task")
        assertTrue(storage.readSavedTasks().isEmpty())
        assertTrue(completed.isEmpty())
        assertCountedOnceInStats(accepted = true)
    }

    @Test
    fun `a Dockerfile that fails validation keeps the task out of the dataset and memory`() = runTest {
        queueTask()
        runExecutionValidation()

        runDockerfileValidation(FakeDockerContentManager(InvalidDockerfile("dockerfile", logs = listOf("F2P passed before the fix"))))

        assertEquals(TaskStatus.FAILED, executionValidated().single().status)
        assertEquals(TaskStatus.FAILED, taskInstances().single().status, "The task instance shows the task's final outcome")
        assertTrue(dockerfileValidated().isEmpty())
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
        assertEquals(false, completed.single().success)
    }

    @Test
    fun `a task that is incomplete after validation is rejected instead of accepted`() = runTest {
        storage.saveNewItems(
            StageDataSlot.TASK_INSTANCES,
            listOf(SearchItem(taskBuilder(CHANGE_ID).apply { problemContext = null })),
            SWETaskBuilder.serializer(),
        )

        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))

        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        assertEquals(TaskStatus.FAILED, executionValidated().single().status)
        assertTrue(dockerfileValidated().isEmpty())
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
        assertEquals(false, completed.single().success)
    }

    @Test
    fun `Dockerfile validation retries a task after an unexpected error`() = runTest {
        queueTask()
        runExecutionValidation()

        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile"), failuresBeforeResult = 1))

        val retried = executionValidated().single()
        assertEquals(TaskStatus.SUCCESS, retried.status)
        assertEquals(1, retried.attempt)
        assertEquals(TaskStatus.RUNNING, taskInstances().single().status, "A retry that recovers is not a failure; the image bake decides the outcome")
        assertEquals(INSTANCE_ID, dockerfileValidated().single().value.task.instanceId)
        assertTrue(completed.isEmpty())
        assertCountedOnceInStats(accepted = true)
    }

    @Test
    fun `Dockerfile validation fails a task once its attempts are used up`() = runTest {
        queueTask()
        runExecutionValidation()

        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile"), failuresBeforeResult = Int.MAX_VALUE))

        val failed = executionValidated().single()
        assertEquals(TaskStatus.FAILED, failed.status)
        assertEquals(MAX_ATTEMPTS, failed.attempt)
        assertTrue(dockerfileValidated().isEmpty())
        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        assertEquals(listOf(false), completed.map { it.success })
        assertCountedOnceInStats(accepted = false)
    }

    @Test
    fun `a task whose queueing for the image bake fails is not remembered as accepted, and goes back to Dockerfile validation's queue`() = runTest {
        queueTask()
        runExecutionValidation()

        assertFailsWith<IOException> {
            runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")), validationStorage = failingToQueue(StageDataSlot.DOCKERFILE_VALIDATED))
        }

        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH), "A rerun would skip a task that the image bake never got")
        assertEquals(TaskStatus.PENDING, executionValidated().single().status)
        assertEquals(0, executionValidated().single().attempt)
    }

    @Test
    fun `a failed retry of Dockerfile validation's own slot is not swallowed`() = runTest {
        queueTask()
        runExecutionValidation()
        val slotUpdateFails = object : SearchStorage by storage {
            override suspend fun <T> recordFailedAttempt(slot: StageDataSlot, item: SearchItem<T>, serializer: KSerializer<T>): Boolean =
                throw IOException("Slot file is not writable")
        }

        assertFailsWith<IOException> {
            runDockerfileValidation(
                FakeDockerContentManager(ValidDockerfile("dockerfile"), failuresBeforeResult = 1),
                validationStorage = LocalValidationStorage(slotUpdateFails),
            )
        }
    }

    @Test
    fun `a retry after the task reached the image bake doesn't queue it for the image bake again`() = runTest {
        failMarkingDoneOnceAfterMovingToBake()

        val validations = CountingDockerContentManager()
        runDockerfileValidation(validations)

        assertEquals(TaskStatus.SUCCESS, executionValidated().single().status)
        assertEquals(1, dockerfileValidated().size, "The task was queued for the image bake twice")
        assertEquals(0, validations.calls, "The retry validated the Dockerfile again")
    }

    @Test
    fun `a retry whose earlier bake has finished validates the task and queues it for the bake again`() = runTest {
        failMarkingDoneOnceAfterMovingToBake()
        storage.updateItemStatus(StageDataSlot.DOCKERFILE_VALIDATED, dockerfileValidated().single(), TaskStatus.FAILED, DockerfileValidatedTask.serializer())

        val validations = CountingDockerContentManager()
        runDockerfileValidation(validations)

        assertEquals(1, validations.calls)
        assertEquals(TaskStatus.SUCCESS, executionValidated().single().status)
        assertEquals(listOf(TaskStatus.PENDING), dockerfileValidated().map { it.status }, "The finished bake is replaced, not kept beside the new one")
    }

    /** Hands the task to the image bake, then fails once to mark its own item done, so the item goes back to its queue. */
    private suspend fun failMarkingDoneOnceAfterMovingToBake() {
        queueTask()
        runExecutionValidation()
        var failMarkingDone = true
        // The task reaches the bake's queue, and marking its own item done then fails.
        val markingDoneFailsOnce = object : SearchStorage by storage {
            override suspend fun <T> updateItemStatus(slot: StageDataSlot, item: SearchItem<T>, newStatus: TaskStatus, serializer: KSerializer<T>) {
                if (slot == StageDataSlot.EXECUTION_VALIDATED && newStatus == TaskStatus.SUCCESS && failMarkingDone) {
                    failMarkingDone = false
                    throw IOException("Slot file is not writable")
                }
                storage.updateItemStatus(slot, item, newStatus, serializer)
            }
        }
        assertFailsWith<IOException> {
            runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")), validationStorage = LocalValidationStorage(markingDoneFailsOnce))
        }
        assertEquals(TaskStatus.PENDING, executionValidated().single().status)
    }

    private class CountingDockerContentManager : DockerContentManager {
        var calls = 0

        override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
            calls++
            return ValidDockerfile("dockerfile")
        }
    }
}

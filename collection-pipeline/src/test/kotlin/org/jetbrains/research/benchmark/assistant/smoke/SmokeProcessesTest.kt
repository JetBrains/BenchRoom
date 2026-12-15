package org.jetbrains.research.benchmark.assistant.smoke

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.smoke.SmokeFixture
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmokeProcessesTest {
    @Test
    fun `search creates two deterministic tasks unique to the run`() = runTest {
        val storage = InMemorySearchStageStorage()

        smokeSearchProcess("run-123", LocalValidationStorage(storage))

        val tasks = storage.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())
        assertEquals(listOf("smoke-accepted-run-123", "smoke-rejected-run-123"), tasks.map { it.value.instanceId })
        assertTrue(tasks.all { it.status == TaskStatus.PENDING })
    }

    @Test
    fun `validation records one accepted and one rejected outcome`() = runTest {
        val files = InMemorySearchStageStorage()
        val storage = OutcomeRecordingStorage(LocalValidationStorage(files))
        smokeSearchProcess("run-456", storage)

        smokeValidationProcess(storage)

        val tasks = files.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())
            .associateBy { it.value.instanceId }
        assertEquals(TaskStatus.SUCCESS, tasks.getValue("smoke-accepted-run-456").status)
        assertEquals(TaskStatus.FAILED, tasks.getValue("smoke-rejected-run-456").status)
        assertEquals(mapOf<String, ValidationStrategy?>("smoke-accepted-run-456" to SmokeFixture.VALIDATION_STRATEGY), storage.acceptedUnder)
        assertEquals(SmokeFixture.VALIDATION_STRATEGY, storage.rejections.getValue("smoke-rejected-run-456").validationStrategy)
        assertEquals(listOf("smoke-accepted-run-456"), files.readSavedTasks().map { it.instanceId })
    }

    @Test
    fun `accepted task carries every field the dataset file requires`() = runTest {
        val storage = InMemorySearchStageStorage()
        val queue = LocalValidationStorage(storage)
        smokeSearchProcess("run-321", queue)

        smokeValidationProcess(queue)

        val datasetEntry = Json.encodeToJsonElement(SWETask.serializer(), storage.readSavedTasks().single()).jsonObject
        val environment = datasetEntry.getValue("environment").jsonObject
        for (key in DATASET_KEYS) {
            assertTrue(datasetEntry[key].let { it != null && it != JsonNull }, "Dataset entry is missing '$key'")
        }
        for (key in listOf("dockerFileContent", "imageUrl")) {
            assertTrue(environment[key].let { it != null && it != JsonNull }, "Dataset environment is missing '$key'")
        }
    }

    @Test
    fun `accepted task is not published as successful when full task persistence fails`() = runTest {
        val delegate = InMemorySearchStageStorage()
        val queue = LocalValidationStorage(FailingFullTaskStorage(delegate))
        smokeSearchProcess("run-789", queue)

        assertFailsWith<IllegalStateException> { smokeValidationProcess(queue) }

        val accepted = delegate.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())
            .single { it.value.instanceId == "smoke-accepted-run-789" }
        assertFalse(accepted.status == TaskStatus.SUCCESS)
    }
}

private val DATASET_KEYS = listOf(
    "patch",
    "test_patch",
    "problem_statement",
    "FAIL_TO_PASS",
    "PASS_TO_PASS",
    "fail_to_pass_test_execution_commands",
    "pass_to_pass_test_execution_commands",
)

private class FailingFullTaskStorage(
    delegate: InMemorySearchStageStorage,
) : SearchStorage by delegate {
    override suspend fun saveFullTask(task: SWETask): Nothing = error("simulated persistence failure")
}

private class OutcomeRecordingStorage(private val delegate: ValidationStorage) : ValidationStorage by delegate {
    val acceptedUnder = mutableMapOf<String, ValidationStrategy?>()
    val rejections = mutableMapOf<String, ExecutionValidationMemoryStatus.Rejected>()

    override suspend fun accept(stage: ValidationStage, task: SWETask, strategy: ValidationStrategy?) {
        acceptedUnder[task.instanceId] = strategy
        delegate.accept(stage, task, strategy)
    }

    override suspend fun reject(stage: ValidationStage, task: SWETaskBuilder, rejection: ExecutionValidationMemoryStatus.Rejected) {
        rejections[task.instanceId] = rejection
        delegate.reject(stage, task, rejection)
    }
}

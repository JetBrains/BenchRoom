package org.jetbrains.research.benchmark.assistant.execution.storage

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.execution.BaseImage
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class LocalValidationStorageTest {

    private val slots = InMemorySearchStageStorage()
    private val storage = LocalValidationStorage(slots)

    @Test
    fun `moving a task to the bake replaces an earlier run's finished bake of it and keeps the others`() = runBlocking {
        val earlier = DockerfileValidatedTask(task("1", problemStatement = "initial"), isDockerInDocker = false)
        val other = DockerfileValidatedTask(task("2"), isDockerInDocker = false)
        slots.saveNewItems(StageDataSlot.DOCKERFILE_VALIDATED, listOf(SearchItem(earlier, status = TaskStatus.SUCCESS), SearchItem(other)), DockerfileValidatedTask.serializer())

        inDockerfileValidation("1")
        storage.moveToImageBake(DockerfileValidatedTask(task("1", problemStatement = "updated"), isDockerInDocker = false))

        val bakes = bakeQueue()
        assertEquals(listOf(other.task.instanceId to TaskStatus.PENDING, earlier.task.instanceId to TaskStatus.PENDING), bakes.map { it.value.task.instanceId to it.status })
        assertEquals("updated", bakes.last().value.task.problemContext.problemStatement)
    }

    @Test
    fun `moving a task to the bake marks it done in Dockerfile validation's queue`() = runBlocking {
        inDockerfileValidation("1")
        storage.moveToImageBake(DockerfileValidatedTask(task("1"), isDockerInDocker = false))

        assertEquals(listOf(TaskStatus.SUCCESS), dockerfileQueue().map { it.status })
        assertEquals(listOf(TaskStatus.PENDING), bakeQueue().map { it.status })
    }

    @Test
    fun `a claim from Dockerfile validation's queue skips a task already in the bake queue and marks it done`() = runBlocking {
        inDockerfileValidation("1")
        // As after a failed write: the task reached the bake queue, but its item in Dockerfile validation's is still PENDING.
        slots.saveNewItems(StageDataSlot.DOCKERFILE_VALIDATED, listOf(SearchItem(DockerfileValidatedTask(task("1"), isDockerInDocker = false))), DockerfileValidatedTask.serializer())

        assertNull(storage.claimForDockerfileValidation())
        assertEquals(listOf(TaskStatus.SUCCESS), dockerfileQueue().map { it.status })
    }

    @Test
    fun `a claim from Dockerfile validation's queue returns a task whose earlier bake has finished`() = runBlocking {
        inDockerfileValidation("1")
        slots.saveNewItems(
            StageDataSlot.DOCKERFILE_VALIDATED,
            listOf(SearchItem(DockerfileValidatedTask(task("1"), isDockerInDocker = false), status = TaskStatus.SUCCESS)),
            DockerfileValidatedTask.serializer(),
        )

        assertNotNull(storage.claimForDockerfileValidation())
    }

    @Test
    fun `a claimed task in a later stage is RUNNING, and its verdict goes to the found task too`() = runBlocking {
        storage.addFoundTasks(listOf(builder("1")))
        assertNotNull(storage.claimForExecutionValidation())
        storage.moveToDockerfileValidation(ExecutionValidatedTask(builder("1"), REPORT))

        val claimed = assertNotNull(storage.claimForDockerfileValidation())
        val whileClaimed = foundTasks().single().status
        storage.fail(ValidationStage.DOCKERFILE_VALIDATION, claimed.value.task.instanceId)

        assertEquals(TaskStatus.RUNNING, whileClaimed)
        assertEquals(TaskStatus.FAILED, foundTasks().single().status)
        assertEquals(TaskStatus.FAILED, dockerfileQueue().single().status)
    }

    @Test
    fun `the first claim of a new run puts back what the run before left between the stages`() = runBlocking {
        storage.addFoundTasks(listOf(builder("1")))
        assertNotNull(storage.claimForExecutionValidation())
        storage.moveToDockerfileValidation(ExecutionValidatedTask(builder("1"), REPORT))
        assertNotNull(storage.claimForDockerfileValidation())
        // The run stops here, with the task claimed for Dockerfile validation.

        val nextRun = LocalValidationStorage(slots)
        val resumed = nextRun.claimForDockerfileValidation()

        assertEquals(builder("1").instanceId, resumed?.value?.task?.instanceId)
        assertEquals(TaskStatus.RUNNING, foundTasks().single().status)
    }

    @Test
    fun `a task that can't be put back stays RUNNING, and the others still go back`() = runBlocking {
        val failing = builder("1").instanceId
        for (changeId in listOf("1", "2")) {
            slots.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(SearchItem(builder(changeId), status = TaskStatus.RUNNING)), SWETaskBuilder.serializer())
            storage.moveToDockerfileValidation(ExecutionValidatedTask(builder(changeId), REPORT))
        }
        val putBackFails = object : SearchStorage by slots {
            override suspend fun <T> updateItemStatus(slot: StageDataSlot, item: SearchItem<T>, newStatus: TaskStatus, serializer: KSerializer<T>) {
                if (slot == StageDataSlot.EXECUTION_VALIDATED && (item.value as ExecutionValidatedTask).task.instanceId == failing) {
                    throw IOException("Slot file is not writable")
                }
                slots.updateItemStatus(slot, item, newStatus, serializer)
            }
        }

        LocalValidationStorage(putBackFails).claimForImageBake()

        assertEquals(
            mapOf(failing to TaskStatus.RUNNING, builder("2").instanceId to TaskStatus.PENDING),
            foundTasks().associate { it.value.instanceId to it.status },
            "A PENDING task whose later-stage item stayed RUNNING would be validated again from scratch",
        )
    }

    /** Puts a task in Dockerfile validation's queue, as execution validation accepting it does. */
    private suspend fun inDockerfileValidation(changeId: String) =
        storage.moveToDockerfileValidation(ExecutionValidatedTask(builder(changeId), REPORT))

    private suspend fun foundTasks() = slots.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())
    private suspend fun dockerfileQueue() = slots.readAllItemsInSlot(StageDataSlot.EXECUTION_VALIDATED, ExecutionValidatedTask.serializer())
    private suspend fun bakeQueue() = slots.readAllItemsInSlot(StageDataSlot.DOCKERFILE_VALIDATED, DockerfileValidatedTask.serializer())

    private companion object {
        val REPORT = ExecutionValidationRuntimeReport(
            failToPass = emptyList(),
            passToPass = emptyList(),
            actions = emptyList(),
            baseImage = BaseImage(tag = "base", dockerfileContent = "FROM ubuntu", isDockerInDocker = false),
            setupCommands = emptyMap(),
        )

        fun builder(changeId: String, problemStatement: String = "problem") = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = changeId).apply {
            problemContext = SWETask.ProblemContext(problemStatement = problemStatement, hintsText = null)
            tests = SWETask.Tests(failToPass = emptyList(), passToPass = emptyList())
            repository.commit = "abc"
            repository.url = "https://github.com/owner/repo"
            repository.environment = Environment(dockerFileContent = "FROM ubuntu")
            codeChange.codePatch = ""
            codeChange.testPatch = ""
            codeChange.createdAt = Instant.fromEpochSeconds(0)
            codeChange.resolvingIssueIds = emptyList()
            codeChange.isCommit = false
        }

        fun task(changeId: String, problemStatement: String = "problem") = builder(changeId, problemStatement).build()
    }
}

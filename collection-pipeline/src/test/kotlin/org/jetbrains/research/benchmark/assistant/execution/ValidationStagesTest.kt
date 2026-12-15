package org.jetbrains.research.benchmark.assistant.execution

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.content.BakeResult
import org.jetbrains.research.benchmark.assistant.docker.content.InvalidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The three stages together, as the pipeline runs them, including reruns.
 */
class ValidationStagesTest : StageStepsTestBase() {
    @Test
    fun `an accepted task goes through all three stages into the dataset`() = runTest {
        queueTask()

        runAllStages(
            dockerContentManager = FakeDockerContentManager(ValidDockerfile("validated dockerfile")),
            imageBaker = FakeImageBaker(BakeResult.Baked("registry/owner_repo-42:latest")),
        )

        assertEquals(TaskStatus.SUCCESS, taskInstances().single().status)
        assertEquals(TaskStatus.SUCCESS, executionValidated().single().status)
        assertEquals(TaskStatus.SUCCESS, dockerfileValidated().single().status)
        val saved = storage.readSavedTasks().single()
        assertEquals(FAIL_TO_PASS, saved.tests.failToPass)
        assertEquals("validated dockerfile", saved.repository.environment?.dockerFileContent)
        assertEquals("registry/owner_repo-42:latest", saved.repository.environment?.imageUrl)
        assertIs<ExecutionValidationMemoryStatus.Accepted>(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
        assertEquals(listOf(TaskExecutionValidationResult(INSTANCE_ID, success = true)), completed)
        assertEquals(1, stats.snapshot().accepted)
    }

    @Test
    fun `a task already in the dataset is replaced when it is validated again`() = runTest {
        storage.saveFullTask(
            taskBuilder(CHANGE_ID).apply {
                tests = SWETask.Tests(failToPass = FAIL_TO_PASS, passToPass = emptyList())
                repository.url = "https://github.com/owner/repo"
                repository.environment = Environment(dockerFileContent = "old dockerfile", imageUrl = null)
            }.build()
        )
        queueTask()

        runAllStages(
            dockerContentManager = FakeDockerContentManager(ValidDockerfile("new dockerfile")),
            imageBaker = FakeImageBaker(BakeResult.Baked(imageUrl = null)),
        )

        assertEquals(listOf("new dockerfile"), storage.readSavedTasks().map { it.repository.environment?.dockerFileContent })
        assertEquals(TaskStatus.SUCCESS, taskInstances().single().status)
    }

    @Test
    fun `each stage's time goes to its own statistic, and the total is their sum`() = runTest {
        queueTask()

        runExecutionValidation(FakeAgent(takes = 3.seconds), timeSource = testScheduler.timeSource)
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile"), takes = 5.seconds), timeSource = testScheduler.timeSource)
        runImageBake(FakeImageBaker(BakeResult.Baked(imageUrl = null), takes = 7.seconds), timeSource = testScheduler.timeSource)

        val snapshot = stats.snapshot()
        assertEquals(3000, snapshot.executionValidationElapsedMs)
        assertEquals(5000, snapshot.dockerfileValidationElapsedMs)
        assertEquals(7000, snapshot.imageBakeElapsedMs)
        assertEquals(15000, snapshot.totalElapsedMs)
        assertEquals(1, snapshot.attempted, "The bake adds time only; the task is counted once")
    }

    @Test
    fun `a rerun after a failed bake bakes the task again`() = runTest {
        queueTask()
        runAllStages(FakeDockerContentManager(ValidDockerfile("dockerfile")), FakeImageBaker(BakeResult.Failed("Container is unhealthy")))
        queueTask()
        val baker = FakeImageBaker(BakeResult.Baked("registry/image:latest"))

        runAllStages(FakeDockerContentManager(ValidDockerfile("dockerfile")), baker)

        assertEquals(1, baker.baked.size, "The earlier run's failed bake kept the task from being baked again")
        assertEquals("registry/image:latest", storage.readSavedTasks().single().repository.environment?.imageUrl)
    }

    @Test
    fun `a rerun after a failed bake does not report the task as done`() = runTest {
        queueTask()
        runAllStages(
            dockerContentManager = FakeDockerContentManager(ValidDockerfile("dockerfile")),
            imageBaker = FakeImageBaker(BakeResult.Failed("Container is unhealthy")),
        )
        queueTask()

        runExecutionValidation()

        assertEquals(listOf(false), completed.map { it.success }, "Only the failed bake is reported")
        assertTrue(storage.readSavedTasks().isEmpty())
    }

    @Test
    fun `a task an earlier run accepted is completed with its baked image, without running a stage again`() = runTest {
        queueTask()
        runAllStages(FakeDockerContentManager(ValidDockerfile("old dockerfile")), FakeImageBaker(BakeResult.Baked("registry/old:latest")))
        val agent = FakeAgent()
        val baker = FakeImageBaker(BakeResult.Baked("registry/new:latest"))
        queueTask()

        runExecutionValidation(agent)
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("new dockerfile")))
        runImageBake(baker)

        assertEquals(0, agent.calls)
        assertTrue(baker.baked.isEmpty())
        val saved = storage.readSavedTasks().single()
        assertEquals("old dockerfile", saved.repository.environment?.dockerFileContent)
        assertEquals("registry/old:latest", saved.repository.environment?.imageUrl)
        assertEquals(TaskStatus.SUCCESS, taskInstances().last().status, "The rerun's task instance")
        assertEquals(listOf(true, true), completed.map { it.success })
    }

    @Test
    fun `a task an earlier run accepted goes through every stage again when the run does not reuse existing tasks`() = runTest {
        queueTask()
        runAllStages(FakeDockerContentManager(ValidDockerfile("old dockerfile")), FakeImageBaker(BakeResult.Baked("registry/old:latest")))
        val agent = FakeAgent()
        queueTask()

        runExecutionValidation(agent, reuseAcceptedTasks = false)
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("new dockerfile")))
        runImageBake(FakeImageBaker(BakeResult.Baked("registry/new:latest")))

        assertEquals(1, agent.calls)
        val saved = storage.readSavedTasks().single()
        assertEquals("new dockerfile", saved.repository.environment?.dockerFileContent)
        assertEquals("registry/new:latest", saved.repository.environment?.imageUrl)
        assertEquals(TaskStatus.SUCCESS, taskInstances().last().status, "The rerun's task instance")
        assertEquals(listOf(true, true), completed.map { it.success })
        val remembered = assertIs<ExecutionValidationMemoryStatus.Accepted>(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
        assertEquals("registry/new:latest", remembered.environment.imageUrl, "The new result replaces the remembered one")
    }

    @Test
    fun `a rerun whose bake fails once retries the new version, not the earlier run's`() = runTest {
        queueTask()
        runAllStages(FakeDockerContentManager(ValidDockerfile("old dockerfile")), FakeImageBaker(BakeResult.Baked("registry/old:latest")))
        queueTask()
        val baker = FakeImageBaker(BakeResult.Baked("registry/new:latest"), failuresBeforeResult = 1)

        runAllStages(FakeDockerContentManager(ValidDockerfile("new dockerfile")), baker, reuseAcceptedTasks = false)

        assertEquals(listOf("new dockerfile"), baker.baked.map { it.task.repository.environment?.dockerFileContent })
        assertEquals("new dockerfile", storage.readSavedTasks().single().repository.environment?.dockerFileContent)
    }

    @Test
    fun `a rerun that rejects a task already in the dataset leaves its dataset entry alone`() = runTest {
        queueTask()
        runAllStages(FakeDockerContentManager(ValidDockerfile("old dockerfile")), FakeImageBaker(BakeResult.Baked("registry/old:latest")))
        queueTask()

        runAllStages(
            FakeDockerContentManager(InvalidDockerfile("dockerfile", logs = listOf("F2P passed before the fix"))),
            FakeImageBaker(BakeResult.Baked("registry/new:latest")),
            reuseAcceptedTasks = false,
        )

        assertEquals(TaskStatus.FAILED, taskInstances().last().status, "The rerun's task instance")
        assertEquals("old dockerfile", storage.readSavedTasks().single().repository.environment?.dockerFileContent)
    }
}

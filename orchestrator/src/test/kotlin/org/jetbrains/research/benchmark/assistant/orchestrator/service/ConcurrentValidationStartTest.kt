package org.jetbrains.research.benchmark.assistant.orchestrator.service

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_ENV_PARAMETERS
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_BUILD_CONFIG_ID
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.ValidationTasks
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.DatabaseFactory
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.TaskInstancesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// Runs on Postgres: the in-memory SQLite the other service tests use has one connection, so two
// starts there can never hold transactions open at the same time.
@Tag("docker")
class ConcurrentValidationStartTest {

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"

        // Same image as docker-compose.yml.
        private val postgres = PostgreSQLContainer("postgres:18-alpine")

        private fun instanceId(i: Int) = "task-$i"

        private fun instanceIdsOf(rowIds: List<String>): List<String> = transaction {
            TaskInstancesTable.selectAll().where { TaskInstancesTable.id inList rowIds }.map { it[TaskInstancesTable.taskInstanceId] }
        }

        // A start that found nothing left to validate took no task, which is no failure of the sharing out either.
        private fun nothingLeftToTake(error: ServiceResult.Error): List<String> {
            assertEquals(ErrorKind.Conflict, error.kind, error.message)
            return emptyList()
        }

        private fun validationParams(maxTasksToValidate: Int?, maxParallelTeamCityBuilds: Int?) = PipelineRunParameters(
            presetName = PRESET_NAME,
            searchParameters = null,
            validationParameters = ValidationParameters(
                maxTasksToValidate = maxTasksToValidate,
                maxParallelTeamCityBuilds = maxParallelTeamCityBuilds,
            ),
            specificCommitHashes = emptyList(),
            specificPrNumbers = emptyList(),
            specificRepoIdentifiers = emptyList(),
        )

        @JvmStatic
        @BeforeAll
        fun startPostgres() {
            postgres.start()
            DatabaseFactory.init(postgres.jdbcUrl, postgres.username, SecretToken(postgres.password))
        }

        @JvmStatic
        @AfterAll
        fun stopPostgres() {
            postgres.stop()
        }
    }

    @Test
    fun `two validation runs started at once on the same collection take different tasks`() = runBlocking {
        val held = setUpHeldStarts("first-pending", taskCount = 200)
        val params = validationParams(maxTasksToValidate = 100, maxParallelTeamCityBuilds = 3)

        val starts = List(2) {
            async(Dispatchers.IO) {
                held.service.startValidation(held.caller, held.scope, params = params, collectionId = held.collectionId, envParameters = TEST_ENV_PARAMETERS)
            }
        }.map { it.await() }

        val tasksPerRun = starts.map { result -> tasksOf(assertIs<ServiceResult.Success<StartedRun>>(result).value) }
        assertEquals(listOf(100, 100), tasksPerRun.map { it.size }, "each run keeps the 100 tasks it asked for")
        assertEquals(200, tasksPerRun.flatten().toSet().size, "no task is in both runs")
    }

    @Test
    fun `two runs over overlapping chosen tasks started at once take each task once, and only chosen ones`() = runBlocking {
        val held = setUpHeldStarts("overlapping-choices", taskCount = 100)
        val choices = listOf((1..60).map(::instanceId), (41..100).map(::instanceId))

        val starts = choices.map { chosen -> async(Dispatchers.IO) { held.validate(chosen) } }.map { it.await() }

        val taken = starts.map(held::takenBy)
        choices.zip(taken).forEach { (chosen, run) -> assertTrue(chosen.containsAll(run), "a run takes only the tasks chosen for it") }
        assertTakenOnceAndKept(held, starts)
        assertEquals((1..100).map(::instanceId).toSet(), taken.flatten().toSet(), "every chosen task went to one of the runs")
    }

    @Test
    fun `two runs over the same chosen tasks started at once share them out, neither failing`() = runBlocking {
        val held = setUpHeldStarts("same-choices", taskCount = 50)
        val chosen = (1..50).map(::instanceId)

        val starts = List(2) { async(Dispatchers.IO) { held.validate(chosen) } }.map { it.await() }

        assertTakenOnceAndKept(held, starts)
        assertEquals(chosen.toSet(), starts.flatMap(held::takenBy).toSet())
    }

    /**
     * What each run filled its batches with, which its builds will validate, holds no task the other run took too,
     * and the database still shows it as that run's: a second run overwriting the first's batch ids would leave it
     * with builds for tasks it no longer has.
     */
    private fun assertTakenOnceAndKept(held: HeldStarts, starts: List<ServiceResult<StartedRun>>) {
        val taken = starts.map(held::takenBy)
        assertEquals(taken.sumOf { it.size }, taken.flatten().toSet().size, "no task was handed to both runs")
        starts.zip(taken).forEach { (start, run) -> assertEquals(run.toSet(), tasksOf(start).toSet(), "the database keeps each run's tasks") }
    }

    private class HeldStarts(
        val service: OrchestratorService,
        val caller: CallerIdentity.User,
        val scope: OwnerScope,
        val collectionId: String,
        private val takenRowsByRun: Map<String, List<String>>,
    ) {
        fun takenBy(result: ServiceResult<StartedRun>): List<String> =
            when (result) {
                is ServiceResult.Success -> instanceIdsOf(takenRowsByRun.getValue(result.value.pipelineRunId))
                is ServiceResult.Error -> nothingLeftToTake(result)
            }

        suspend fun validate(chosen: List<String>): ServiceResult<StartedRun> = service.startValidation(
            caller,
            scope,
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = null,
                validationParameters = ValidationTasks.Chosen(chosen).toValidationParameters(maxParallelTeamCityBuilds = null),
                specificCommitHashes = emptyList(),
                specificPrNumbers = emptyList(),
                specificRepoIdentifiers = emptyList(),
            ),
            collectionId = collectionId,
            envParameters = TEST_ENV_PARAMETERS,
        )
    }

    /**
     * A collection of [taskCount] pending tasks, owned by a user of its own, and a service whose validation starts are
     * held until two of them have read the pending tasks. That is the moment a double click or two users starting
     * validation together would hit: neither has assigned anything yet.
     */
    private suspend fun setUpHeldStarts(name: String, taskCount: Int): HeldStarts {
        val userRepo = UserRepository(Dispatchers.IO)
        val caller = testCaller(userRepo, "$name@example.com")
        val scope = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL).scopeFor(caller)
        val configRepo = ConfigRepository(Dispatchers.IO)
        val collectionRepo = CollectionRepository(Dispatchers.IO)
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = caller.id, ownerEmail = caller.email)
        val collection = collectionRepo.testCollection(COLLECTION_TAG, caller)

        val taskInstanceRepo = spyk(TaskInstanceRepository(Dispatchers.IO))
        taskInstanceRepo.saveAll(collection.id, (1..taskCount).map(::taskInstance))
        val reads = AtomicInteger()
        val bothRead = CompletableDeferred<Unit>()
        coEvery { taskInstanceRepo.findPendingIds(any(), any(), any()) } coAnswers {
            val pending = callOriginal()
            if (reads.incrementAndGet() == 2) bothRead.complete(Unit)
            withTimeout(10.seconds) { bothRead.await() }
            pending
        }
        val takenRowsByRun = ConcurrentHashMap<String, List<String>>()
        coEvery { taskInstanceRepo.createBatchesWithPendingTasks(any(), any(), any(), any()) } coAnswers {
            callOriginal().also { takenRowsByRun[firstArg()] = it.values.flatten() }
        }

        val teamCityClient = mockk<TeamCityClient>()
        every { teamCityClient.buildConfigId } returns TEST_BUILD_CONFIG_ID
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } answers { "tc-${UUID.randomUUID()}" }
        val service = OrchestratorService(
            runRepo = PipelineRunRepository(Dispatchers.IO),
            batchRepo = ValidationBatchRepository(Dispatchers.IO),
            buildRepo = BuildRepository(Dispatchers.IO),
            collectionRepo = collectionRepo,
            configRepo = configRepo,
            taskInstanceRepo = taskInstanceRepo,
            executionValidationMemoryRepo = mockk(relaxed = true),
            teamCityClient = teamCityClient,
        )
        return HeldStarts(service, caller, scope, collection.id, takenRowsByRun)
    }

    private fun tasksOf(result: ServiceResult<StartedRun>): List<String> =
        when (result) {
            is ServiceResult.Success -> tasksOf(result.value).map { it[TaskInstancesTable.taskInstanceId] }
            is ServiceResult.Error -> nothingLeftToTake(result)
        }

    private fun tasksOf(run: StartedRun) = transaction {
        TaskInstancesTable.selectAll().where { TaskInstancesTable.batchId inList run.batchIds }.toList()
    }


    private fun taskInstance(i: Int) = TaskInstance(
        instanceId = instanceId(i),
        changeId = i.toString(),
        repo = "test-owner/test-repo",
        baseCommit = "abc123",
        patch = "diff --git a/file.kt b/file.kt",
        problemStatement = "Test problem statement",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        isCommit = false,
        status = TaskStatus.PENDING,
        version = null,
    )
}

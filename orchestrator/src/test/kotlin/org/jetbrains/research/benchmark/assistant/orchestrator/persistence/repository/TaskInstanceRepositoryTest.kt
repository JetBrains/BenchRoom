package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidatedTasksTable
import org.jetbrains.research.benchmark.assistant.orchestrator.shareAcceptance
import org.jetbrains.research.benchmark.assistant.orchestrator.testAcceptedOutcome
import org.jetbrains.research.benchmark.assistant.orchestrator.testExecutionReport
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.TaskInstancesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidationBatchesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.service.VisibilityPolicy

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.orchestrator.arrangeTaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.putInBatch
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Direct repository-level coverage for the atomic claim methods added in this branch.
 *
 * Note on concurrency: the test harness uses a single-connection in-memory SQLite via
 * [SingleConnectionDataSource], so writes are serialized — true wall-clock racing between
 * transactions is not exercised. The "concurrent" test below verifies the contract
 * (each task claimed at most once across many callers), but the inter-transaction
 * race-loop branch of `claimNextPendingMatching` cannot be deterministically triggered
 * here without injecting between SELECT and UPDATE. That branch is documented in source
 * and is exercised against a real Postgres in integration runs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskInstanceRepositoryTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var memoryRepo: ExecutionValidationMemoryRepository
    private lateinit var buildRepo: BuildRepository

    companion object {
        private const val PRESET_NAME = "claim-test-preset"
        private const val COLLECTION_TAG = "claim-test-tag"
        private const val BATCH_A = "batch-A"
        private const val BATCH_B = "batch-B"
        private const val RUN_ID = "run-1"
        private const val SHARED_TASK_ID = "shared-task"
        private val REPORT = testExecutionReport()

        // Confined to one thread: SingleConnectionDataSource shares a single JDBC connection
        // that is not safe to drive concurrently. See the concurrent-claims test below.
        private val dbDispatcher = Dispatchers.IO.limitedParallelism(1)

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        userRepo = UserRepository(Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(dbDispatcher)
        collectionRepo = CollectionRepository(dbDispatcher)
        taskInstanceRepo = TaskInstanceRepository(dbDispatcher)
        memoryRepo = ExecutionValidationMemoryRepository(dbDispatcher)
        buildRepo = BuildRepository(dbDispatcher)
    }

    // --- claimNextTaskInstance(batchId) -------------------------------------------------

    @Test
    fun `claimNextTaskInstance returns a task from the requested batch and flips it to RUNNING`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val taskDbId = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE).single()
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(taskDbId) to BATCH_A),
            buildAssignments = emptyList(),
        )

        val claimed = taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        assertNotNull(claimed)
        assertEquals(TaskStatus.RUNNING, claimed.status)
        val statusInDb = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.id eq taskDbId }
                .single()[TaskInstancesTable.status]
        }
        assertEquals(TaskStatus.RUNNING.name, statusInDb)
    }

    @Test
    fun `claimNextTaskInstance returns null when no PENDING tasks exist in the batch`() = runTest {
        val claimed = taskInstanceRepo.claimNextTaskInstance("does-not-exist", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        assertNull(claimed)
    }

    @Test
    fun `claimNextTaskInstance returns null when all tasks in the batch are already RUNNING`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 2)
        val taskIds = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskIds to BATCH_A),
            buildAssignments = emptyList(),
        )
        // Drain both via claim, leaving everything RUNNING.
        assertNotNull(taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All))
        assertNotNull(taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All))

        val third = taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        assertNull(third)
    }

    @Test
    fun `claimNextTaskInstance does not pick tasks from a different batch`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 2)
        val (taskInA, taskInB) = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(taskInA) to BATCH_A, listOf(taskInB) to BATCH_B),
            buildAssignments = emptyList(),
        )

        val claimedFromA = taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)
        val secondFromA = taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        assertNotNull(claimedFromA)
        assertNull(secondFromA, "batch A only had one task; second claim must not steal from batch B")
        val batchBStatus = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.id eq taskInB }
                .single()[TaskInstancesTable.status]
        }
        assertEquals(TaskStatus.PENDING.name, batchBStatus)
    }

    @Test
    fun `claimNextTaskInstance ignores PENDING tasks in the same collection that have no batch`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 2)
        val ids = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)
        val assignedToBatch = ids.first()
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(assignedToBatch) to BATCH_A),
            buildAssignments = emptyList(),
        )

        val first = taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)
        val second = taskInstanceRepo.claimNextTaskInstance(BATCH_A, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        assertNotNull(first)
        assertNull(second, "the unassigned PENDING task must not be reachable via batch-scoped claim")
    }

    // --- behavior under repeated / concurrent claims ------------------------------------

    @Test
    fun `sequential claims drain all PENDING tasks and then return null`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 5)

        val claimed = mutableListOf<Claimed>()
        while (true) {
            val next = claimIn(collectionId) ?: break
            claimed += next
        }

        assertEquals(5, claimed.size)
        assertEquals(5, claimed.map { it.task.instanceId }.toSet().size, "each task must be claimed exactly once")
        assertTrue(claimed.all { it.task.status == TaskStatus.RUNNING })
    }

    @Test
    fun `concurrent claims never return the same task twice`() = runTest {
        // We can only verify "no double-claim" here, not "every task gets claimed".
        // Reason: SingleConnectionDataSource shares one JDBC connection across IO-pool
        // threads, which is not thread-safe at the transaction level — a Postgres-backed
        // integration test is needed to verify full coverage under real concurrency.
        val batch = batchOf(setUpCollectionWithTasks(count = 10))

        val results = coroutineScope {
            (1..20).map {
                async { taskInstanceRepo.claimNextTaskInstance(batch, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All) }
            }.awaitAll()
        }

        val claimedIds = results.filterNotNull().map { it.instanceId }
        assertEquals(
            claimedIds.size,
            claimedIds.toSet().size,
            "no two callers may receive the same instanceId",
        )
        assertTrue(claimedIds.size <= 10, "cannot claim more tasks than exist")
    }

    // --- updateStatus ------------------------------------------------------------------

    @Test
    fun `updateClaimedStatus moves the claimed task to the new status`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))

        val updated = taskInstanceRepo.updateClaimedStatus(collectionId, claimed.task.instanceId, claimed.batchId, TaskStatus.PENDING, OwnerScope.All)

        assertTrue(updated)
        assertEquals(TaskStatus.PENDING, taskInstanceRepo.findByTaskInstanceId(claimed.task.instanceId, OwnerScope.All)?.status)
    }

    @Test
    fun `updateClaimedStatus is refused for a task in the batch that is not claimed`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val instanceId = taskIn(collectionId).instanceId
        val batch = batchOf(collectionId)

        val updated = taskInstanceRepo.updateClaimedStatus(collectionId, instanceId, batch, TaskStatus.FAILED, OwnerScope.All)

        assertFalse(updated)
        assertEquals(TaskStatus.PENDING, taskIn(collectionId).status)
    }

    @Test
    fun `updateClaimedStatus returns false when the task does not exist`() = runTest {
        val updated = taskInstanceRepo.updateClaimedStatus("no-collection", "does-not-exist", "no-batch", TaskStatus.SUCCESS, OwnerScope.All)

        assertFalse(updated)
    }

    @Test
    fun `updateClaimedStatus does not modify other fields`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        val before = claimed.task

        taskInstanceRepo.updateClaimedStatus(collectionId, before.instanceId, claimed.batchId, TaskStatus.FAILED, OwnerScope.All)

        val after = taskInstanceRepo.findByTaskInstanceId(before.instanceId, OwnerScope.All)
        assertNotNull(after)
        assertEquals(TaskStatus.FAILED, after.status)
        assertEquals(before.patch, after.patch)
        assertEquals(before.problemStatement, after.problemStatement)
        assertEquals(before.changeId, after.changeId)
        assertEquals(before.baseCommit, after.baseCommit)
    }

    @Test
    fun `updateClaimedStatus persists the attempt count and it survives re-read and re-claim`() = runTest {
        // Regression for the infinite loop: the attempt count must be stored so a re-claimed task
        // keeps climbing toward maxAttempts instead of resetting to 0 on every claim.
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        assertEquals(0, claimed.task.attempt)

        taskInstanceRepo.updateClaimedStatus(collectionId, claimed.task.instanceId, claimed.batchId, TaskStatus.PENDING, OwnerScope.All, newAttemptNumber = 2)

        assertEquals(2, taskInstanceRepo.findByTaskInstanceId(claimed.task.instanceId, OwnerScope.All)?.attempt)
        // A subsequent claim carries the persisted attempt through to the worker.
        assertEquals(2, claimIn(collectionId)?.task?.attempt)
    }

    @Test
    fun `updateClaimedStatus leaves the attempt count untouched when none is provided`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        taskInstanceRepo.updateClaimedStatus(collectionId, claimed.task.instanceId, claimed.batchId, TaskStatus.PENDING, OwnerScope.All, newAttemptNumber = 2)
        val reclaimed = assertNotNull(claimIn(collectionId))

        taskInstanceRepo.updateClaimedStatus(collectionId, reclaimed.task.instanceId, reclaimed.batchId, TaskStatus.SUCCESS, OwnerScope.All)

        assertEquals(2, taskInstanceRepo.findByTaskInstanceId(claimed.task.instanceId, OwnerScope.All)?.attempt)
    }

    // --- updateAll ---------------------------------------------------------------------

    @Test
    fun `updateAll stores the execution validation report, and a later update without one keeps it`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val task = taskInstanceRepo.findByCollectionId(collectionId, status = null, scope = OwnerScope.All, page = Page.UNBOUNDED).single()
        val report = testExecutionReport(isDockerInDocker = true)

        taskInstanceRepo.updateAll(collectionId, listOf(task.copy(executionValidationReport = report)), OwnerScope.All)
        taskInstanceRepo.updateAll(collectionId, listOf(task.copy(dockerFileContent = "FROM ubuntu", executionValidationReport = null)), OwnerScope.All)

        val saved = taskInstanceRepo.findByTaskInstanceId(task.instanceId, OwnerScope.All)
        assertNotNull(saved)
        assertEquals(report, saved.executionValidationReport)
        assertEquals("FROM ubuntu", saved.dockerFileContent)
        assertEquals(report, claimIn(collectionId, ValidationStage.IMAGE_BAKE)?.task?.executionValidationReport)
    }

    // --- validation stages ---------------------------------------------------------------

    @Test
    fun `a claim takes only a task waiting for its stage, which its saved results tell`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 3)
        val (fresh, executed, dockerfiled) = taskInstanceRepo.findByCollectionId(collectionId, status = null, scope = OwnerScope.All, page = Page.UNBOUNDED)
        taskInstanceRepo.updateAll(collectionId, listOf(executed.copy(executionValidationReport = REPORT)), OwnerScope.All)
        taskInstanceRepo.updateAll(collectionId, listOf(dockerfiled.copy(executionValidationReport = REPORT, dockerFileContent = "FROM ubuntu")), OwnerScope.All)

        fun claim(stage: ValidationStage) = runBlocking { claimIn(collectionId, stage)?.task?.instanceId }

        assertEquals(dockerfiled.instanceId, claim(ValidationStage.IMAGE_BAKE))
        assertEquals(executed.instanceId, claim(ValidationStage.DOCKERFILE_VALIDATION))
        assertEquals(fresh.instanceId, claim(ValidationStage.EXECUTION_VALIDATION))
        assertNull(claim(ValidationStage.EXECUTION_VALIDATION))
    }

    @Test
    fun `saveStageResults saves the results and puts the task back as PENDING for the next stage, with a fresh attempt count`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        val instanceId = claimed.task.instanceId
        taskInstanceRepo.updateClaimedStatus(collectionId, instanceId, claimed.batchId, TaskStatus.RUNNING, OwnerScope.All, newAttemptNumber = 2)

        assertTrue(taskInstanceRepo.saveStageResults(collectionId, claimed.batchId, claimed.task.copy(executionValidationReport = REPORT), OwnerScope.All))

        val saved = assertNotNull(taskInstanceRepo.findByTaskInstanceId(instanceId, OwnerScope.All))
        assertEquals(TaskStatus.PENDING, saved.status)
        assertEquals(0, saved.attempt)
        assertEquals(REPORT, saved.executionValidationReport)
        assertEquals(instanceId, claimIn(collectionId, ValidationStage.DOCKERFILE_VALIDATION)?.task?.instanceId)
    }

    @Test
    fun `saveStageResults for a task that is no longer claimed reports it and writes nothing`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        taskInstanceRepo.updateClaimedStatus(collectionId, claimed.task.instanceId, claimed.batchId, TaskStatus.PENDING, OwnerScope.All)

        assertFalse(taskInstanceRepo.saveStageResults(collectionId, claimed.batchId, claimed.task.copy(executionValidationReport = REPORT), OwnerScope.All))
        assertNull(taskInstanceRepo.findByTaskInstanceId(claimed.task.instanceId, OwnerScope.All)?.executionValidationReport)
    }

    // --- findByCollectionIdAfter ---------------------------------------------------------

    @Test
    fun `findByCollectionIdAfter reads strictly after the cursor in instance id order`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 5)
        val ids = taskInstanceRepo.findByCollectionId(collectionId, status = null, scope = OwnerScope.All, page = Page.UNBOUNDED).map { it.instanceId }

        val first = taskInstanceRepo.findByCollectionIdAfter(collectionId, OwnerScope.All, status = null, after = null, limit = 2)
        val next = taskInstanceRepo.findByCollectionIdAfter(collectionId, OwnerScope.All, status = null, after = ids[1], limit = 2)

        assertEquals(ids.subList(0, 2), first.map { it.instanceId })
        assertEquals(ids.subList(2, 4), next.map { it.instanceId })
    }

    @Test
    fun `findByCollectionIdAfter keeps the status filter`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 4)
        val ids = taskInstanceRepo.findByCollectionId(collectionId, status = null, scope = OwnerScope.All, page = Page.UNBOUNDED).map { it.instanceId }
        arrangeTaskStatus(collectionId, ids[0], TaskStatus.SUCCESS)
        arrangeTaskStatus(collectionId, ids[2], TaskStatus.SUCCESS)

        val accepted = taskInstanceRepo.findByCollectionIdAfter(collectionId, OwnerScope.All, TaskStatus.SUCCESS, after = ids[0], limit = 10)

        assertEquals(listOf(ids[2]), accepted.map { it.instanceId })
    }

    // --- createBatchesWithPendingTasks ---------------------------------------------------

    @Test
    fun `createBatchesWithPendingTasks fills the batches in order up to their sizes`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 5)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(2, 3))

        assertEquals(listOf(2, 3), tasksByBatch.values.map { it.size })
        assertEquals(5, tasksByBatch.values.flatten().toSet().size)
    }

    @Test
    fun `createBatchesWithPendingTasks stores the batch it returns on each task`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 3)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(1, 2))

        for ((batchId, taskIds) in tasksByBatch) {
            assertEquals(taskIds.map { batchId }, taskIds.map(::batchIdOf))
        }
    }

    @Test
    fun `createBatchesWithPendingTasks creates no batch for which no task is left`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 4)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(3, 3, 3))

        assertEquals(listOf(3, 1), tasksByBatch.values.map { it.size })
        assertEquals(tasksByBatch.keys, batchIdsOfRun(RUN_ID))
    }

    @Test
    fun `createBatchesWithPendingTasks creates nothing when no task is pending`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 0)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(3))

        assertTrue(tasksByBatch.isEmpty())
        assertTrue(batchIdsOfRun(RUN_ID).isEmpty())
    }

    @Test
    fun `createBatchesWithPendingTasks takes only pending tasks that no batch holds yet`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 3)
        val (alreadyBatched, unbatched, _) = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)
        taskInstanceRepo.assignBatchesAndBuilds(listOf(listOf(alreadyBatched) to BATCH_A), emptyList())
        arrangeTaskStatus(collectionId, "$PRESET_NAME-$COLLECTION_TAG-task-3", TaskStatus.SUCCESS)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(3))

        assertEquals(listOf(unbatched), tasksByBatch.values.single())
        assertEquals(BATCH_A, batchIdOf(alreadyBatched))
    }

    @Test
    fun `createBatchesWithPendingTasks takes the tasks closest to done first`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 3)
        val (_, executed, dockerfiled) = taskInstanceRepo.findByCollectionId(collectionId, status = null, scope = OwnerScope.All, page = Page.UNBOUNDED)
        taskInstanceRepo.updateAll(collectionId, listOf(executed.copy(executionValidationReport = REPORT)), OwnerScope.All)
        taskInstanceRepo.updateAll(collectionId, listOf(dockerfiled.copy(executionValidationReport = REPORT, dockerFileContent = "FROM ubuntu")), OwnerScope.All)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(2))

        assertEquals(listOf(dockerfiled.instanceId, executed.instanceId), tasksByBatch.values.single().map(::instanceIdOf))
    }

    @Test
    fun `createBatchesWithPendingTasks does not take tasks from another collection`() = runTest {
        val collectionA = setUpCollectionWithTasks(presetName = "cfg-A", tag = "tag-A", count = 2)
        val collectionB = setUpCollectionWithTasks(presetName = "cfg-B", tag = "tag-B", count = 2)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionA, listOf(4))

        assertEquals(2, tasksByBatch.values.single().size)
        assertEquals(2, taskInstanceRepo.findPendingIds(collectionB, Int.MAX_VALUE).size)
    }

    @Test
    fun `createBatchesWithPendingTasks among chosen tasks takes only those`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 5)
        val chosen = listOf(taskOfCollection(2), taskOfCollection(4))

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(1, 1), among = chosen)

        assertEquals(chosen.map(::dbIdOf).toSet(), tasksByBatch.values.flatten().toSet())
        assertEquals(3, taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE).size)
    }

    @Test
    fun `createBatchesWithPendingTasks among chosen tasks leaves out those another run holds or that are validated`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 3)
        taskInstanceRepo.assignBatchesAndBuilds(listOf(listOf(dbIdOf(taskOfCollection(1))) to BATCH_A), emptyList())
        arrangeTaskStatus(collectionId, taskOfCollection(2), TaskStatus.SUCCESS)
        val chosen = (1..3).map(::taskOfCollection)

        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(RUN_ID, collectionId, listOf(3), among = chosen)

        assertEquals(listOf(dbIdOf(taskOfCollection(3))), tasksByBatch.values.single())
        assertEquals(BATCH_A, batchIdOf(dbIdOf(taskOfCollection(1))))
    }

    @Test
    fun `findPendingIds among chosen tasks counts only those that are pending and in no batch`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 4)
        taskInstanceRepo.assignBatchesAndBuilds(listOf(listOf(dbIdOf(taskOfCollection(1))) to BATCH_A), emptyList())

        val pending = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE, among = (1..3).map(::taskOfCollection))

        assertEquals(listOf(2, 3).map { dbIdOf(taskOfCollection(it)) }.toSet(), pending.toSet())
    }

    // --- validation candidates -----------------------------------------------------------

    @Test
    fun `validation candidates include the pending tasks a stopped or failed newest build left in its batch`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 4)
        putInBatchWithBuild(collectionId, 2, BuildState.CANCELED)
        putInBatchWithBuild(collectionId, 3, BuildState.FAILED)
        putInBatchWithBuild(collectionId, 4, BuildState.FINISHED, error = "Agent crashed")

        val candidates = taskInstanceRepo.validationCandidateSummaries(collectionId, OwnerScope.All, Page.UNBOUNDED)

        assertEquals((1..4).map(::taskOfCollection), candidates.map { it.instanceId })
        assertEquals(4, taskInstanceRepo.countValidationCandidates(collectionId, OwnerScope.All))
    }

    @Test
    fun `validation candidates leave out validated tasks and those of a batch whose newest build is going or not launched yet`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 5)
        putInBatchWithBuild(collectionId, 2, BuildState.RUNNING)
        buildRepo.create(Build.restartOf(putInBatchWithBuild(collectionId, 3, BuildState.CANCELED), "restart-of-3"))
        putInBatch(collectionId, taskOfCollection(4), "batch-of-a-run-still-launching")
        arrangeTaskStatus(collectionId, taskOfCollection(5), TaskStatus.SUCCESS)

        val candidates = taskInstanceRepo.validationCandidateSummaries(collectionId, OwnerScope.All, Page.UNBOUNDED)

        assertEquals(listOf(taskOfCollection(1)), candidates.map { it.instanceId })
        assertEquals(1, taskInstanceRepo.countValidationCandidates(collectionId, OwnerScope.All))
    }

    @Test
    fun `validation candidates of another owner's collection are not listed`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 2)
        val someoneElse = OwnerScope.Owners(listOf("someone-else"))

        assertEquals(emptyList(), taskInstanceRepo.validationCandidateSummaries(collectionId, someoneElse, Page.UNBOUNDED))
        assertEquals(0, taskInstanceRepo.countValidationCandidates(collectionId, someoneElse))
    }

    // --- existsInCollection --------------------------------------------------------------

    @Test
    fun `existsInCollection holds a task whatever state it is in`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        arrangeTaskStatus(collectionId, SHARED_TASK_ID, TaskStatus.FAILED)

        assertTrue(taskInstanceRepo.existsInCollection(collectionId, SHARED_TASK_ID, OwnerScope.All))
    }

    @Test
    fun `existsInCollection does not see a task only another collection holds`() = runTest {
        val collectionId = setUpCollection()
        val otherCollectionId = setUpCollection(tag = "other-tag")
        taskInstanceRepo.saveAll(otherCollectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        assertFalse(taskInstanceRepo.existsInCollection(collectionId, SHARED_TASK_ID, OwnerScope.All))
    }

    @Test
    fun `existsInCollection does not answer about another owner's collection`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        assertFalse(taskInstanceRepo.existsInCollection(collectionId, SHARED_TASK_ID, OwnerScope.Owners(listOf("someone-else"))))
    }

    // --- findInstanceIdsInCollection -----------------------------------------------------

    @Test
    fun `findInstanceIdsInCollection names those of the tasks the collection holds, whatever their state`() = runTest {
        val collectionId = setUpCollection()
        val otherCollectionId = setUpCollection(tag = "other-tag")
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem("held", prNumber = 1), taskItem("validated", prNumber = 2)))
        arrangeTaskStatus(collectionId, "validated", TaskStatus.FAILED)
        taskInstanceRepo.saveAll(otherCollectionId, listOf(taskItem("elsewhere", prNumber = 3)))

        val held = taskInstanceRepo.findInstanceIdsInCollection(collectionId, listOf("held", "validated", "elsewhere", "unknown"), OwnerScope.All)

        assertEquals(setOf("held", "validated"), held)
    }

    @Test
    fun `findInstanceIdsInCollection does not answer about another owner's collection`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        val held = taskInstanceRepo.findInstanceIdsInCollection(collectionId, listOf(SHARED_TASK_ID), OwnerScope.Owners(listOf("someone-else")))

        assertTrue(held.isEmpty())
    }

    // --- one task, several collections ---------------------------------------------------

    @Test
    fun `a task another collection holds is stored again for this one`() = runTest {
        val first = setUpCollection()
        val second = setUpCollection(tag = "second-tag")
        taskInstanceRepo.saveAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        val added = taskInstanceRepo.saveAll(second, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        assertEquals(1, added)
        assertEquals(2L, transaction { TaskInstancesTable.selectAll().count() })
        assertEquals(SHARED_TASK_ID, taskIn(second).instanceId)
    }

    @Test
    fun `a task the collection already holds is skipped`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        val added = taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1).copy(problemStatement = "Again")))

        assertEquals(0, added)
        assertEquals(1L, taskInstanceRepo.countByCollectionId(collectionId, OwnerScope.All))
        assertEquals("Test problem", taskIn(collectionId).problemStatement)
    }

    @Test
    fun `a task removed from the collection is gone, whatever its status`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        arrangeTaskStatus(collectionId, SHARED_TASK_ID, TaskStatus.RUNNING)

        assertTrue(taskInstanceRepo.deleteTaskInstance(collectionId, SHARED_TASK_ID))

        assertEquals(0L, taskInstanceRepo.countByCollectionId(collectionId, OwnerScope.All))
    }

    @Test
    fun `removing a task from one collection leaves the copy another collection holds`() = runTest {
        val first = setUpCollection(tag = "first")
        val second = setUpCollection(tag = "second")
        taskInstanceRepo.saveAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        taskInstanceRepo.saveAll(second, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        taskInstanceRepo.deleteTaskInstance(first, SHARED_TASK_ID)

        assertEquals(0L, taskInstanceRepo.countByCollectionId(first, OwnerScope.All))
        assertEquals(1L, taskInstanceRepo.countByCollectionId(second, OwnerScope.All))
    }

    @Test
    fun `a removed task is collected again by the next search, and its shared acceptance stays`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        recordAsWorker(collectionId, testAcceptedOutcome(SHARED_TASK_ID))
        taskInstanceRepo.deleteTaskInstance(collectionId, SHARED_TASK_ID)

        val written = taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        assertEquals(1, written)
        assertEquals(TaskStatus.PENDING, taskIn(collectionId).status)
        assertNotNull(
            transaction { ValidatedTasksTable.selectAll().singleOrNull() },
            "the shared acceptance outlives the task removed from the collection",
        )
    }

    @Test
    fun `an outcome for a claimed task removed since the claim writes nothing`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        taskInstanceRepo.deleteTaskInstance(collectionId, claimed.task.instanceId)

        val written = taskInstanceRepo.recordClaimedOutcome(
            collectionId = collectionId,
            batchId = claimed.batchId,
            outcome = testAcceptedOutcome(claimed.task.instanceId),
            scope = OwnerScope.All,
        )

        assertFalse(written)
        assertNull(transaction { ValidatedTasksTable.selectAll().singleOrNull() }, "a dropped result shares nothing")
    }

    @Test
    fun `an outcome for a task collected again does not land on it, even once a later run claimed it`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        taskInstanceRepo.deleteTaskInstance(collectionId, claimed.task.instanceId)
        taskInstanceRepo.saveAll(collectionId, listOf(claimed.task))
        putInBatch(collectionId, claimed.task.instanceId, "later-run-batch")
        assertNotNull(taskInstanceRepo.claimNextTaskInstance("later-run-batch", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All))

        val written = taskInstanceRepo.recordClaimedOutcome(
            collectionId = collectionId,
            batchId = claimed.batchId,
            outcome = testAcceptedOutcome(claimed.task.instanceId),
            scope = OwnerScope.All,
        )

        assertFalse(written)
        assertEquals(TaskStatus.RUNNING, taskIn(collectionId).status)
    }

    @Test
    fun `an outcome names the batch the task was claimed from and is written while it is still claimed there`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))

        val written = taskInstanceRepo.recordClaimedOutcome(
            collectionId = collectionId,
            batchId = claimed.batchId,
            outcome = testAcceptedOutcome(claimed.task.instanceId),
            scope = OwnerScope.All,
        )

        assertTrue(written)
        assertEquals(TaskStatus.SUCCESS, taskIn(collectionId).status)
    }

    @Test
    fun `a status write for a claimed task that was removed is refused`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        taskInstanceRepo.deleteTaskInstance(collectionId, claimed.task.instanceId)

        val updated = taskInstanceRepo.updateClaimedStatus(
            collectionId = collectionId,
            taskInstanceId = claimed.task.instanceId,
            batchId = claimed.batchId,
            newStatus = TaskStatus.PENDING,
            scope = OwnerScope.All,
        )

        assertFalse(updated)
    }

    @Test
    fun `an outcome for a claim that was returned to the queue writes nothing`() = runTest {
        val collectionId = setUpCollectionWithTasks(count = 1)
        val claimed = assertNotNull(claimIn(collectionId))
        taskInstanceRepo.updateClaimedStatus(collectionId, claimed.task.instanceId, claimed.batchId, TaskStatus.PENDING, OwnerScope.All)

        val written = taskInstanceRepo.recordClaimedOutcome(
            collectionId = collectionId,
            batchId = claimed.batchId,
            outcome = testAcceptedOutcome(claimed.task.instanceId),
            scope = OwnerScope.All,
        )

        assertFalse(written)
        assertEquals(TaskStatus.PENDING, taskIn(collectionId).status)
    }

    @Test
    fun `each collection validates a task on its own`() = runTest {
        val first = setUpCollection()
        val second = setUpCollection(tag = "second-tag")
        taskInstanceRepo.saveAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        taskInstanceRepo.saveAll(second, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        assertNotNull(claimIn(first))
        arrangeTaskStatus(first, SHARED_TASK_ID, TaskStatus.SUCCESS)

        assertEquals(TaskStatus.SUCCESS, taskIn(first).status)
        assertEquals(TaskStatus.PENDING, taskIn(second).status)
    }

    @Test
    fun `updating a task changes only the collection named`() = runTest {
        val first = setUpCollection()
        val second = setUpCollection(tag = "second-tag")
        taskInstanceRepo.saveAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        taskInstanceRepo.saveAll(second, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        val updated = taskInstanceRepo.updateAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1).copy(problemStatement = "Updated")), OwnerScope.All)

        assertEquals(1, updated)
        assertEquals("Updated", taskIn(first).problemStatement)
        assertEquals("Test problem", taskIn(second).problemStatement)
    }

    @Test
    fun `findByTaskInstanceId shows the task as the collection that touched it last holds it`() = runTest {
        val first = setUpCollection()
        val second = setUpCollection(tag = "second-tag")
        taskInstanceRepo.saveAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        taskInstanceRepo.saveAll(second, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        Thread.sleep(10) // "last" is by updated_at, which must not tie with the uploads

        arrangeTaskStatus(second, SHARED_TASK_ID, TaskStatus.FAILED)

        assertEquals(TaskStatus.FAILED, taskInstanceRepo.findByTaskInstanceId(SHARED_TASK_ID, OwnerScope.All)?.status)
    }

    // --- recordValidationOutcome --------------------------------------------------------

    @Test
    fun `an acceptance completes the task with its results and shares them`() = runTest {
        val first = setUpCollection()
        val second = setUpCollection(tag = "second-tag")
        taskInstanceRepo.saveAll(first, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        taskInstanceRepo.saveAll(second, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val outcome = testAcceptedOutcome(SHARED_TASK_ID)

        assertTrue(recordAsWorker(first, outcome))

        val task = taskIn(first)
        assertEquals(TaskStatus.SUCCESS, task.status)
        assertEquals(ValidationStrategy.SWE_BENCH, task.validationStrategy)
        assertEquals(outcome.tests.failToPass, task.failToPass)
        assertEquals(outcome.environment.dockerFileContent, task.dockerFileContent)
        assertEquals(outcome, memoryRepo.findValidatedTask(SHARED_TASK_ID, ValidationStrategy.SWE_BENCH))
        assertNull(taskIn(second).dockerFileContent, "the other collection keeps its own copy")
        assertEquals(TaskStatus.PENDING, taskIn(second).status)
    }

    @Test
    fun `a rejection of a task collected again keeps the shared acceptance`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val accepted = testAcceptedOutcome(SHARED_TASK_ID)
        assertTrue(claimAndRecord(collectionId, accepted))
        assertTrue(taskInstanceRepo.deleteTaskInstance(collectionId, SHARED_TASK_ID))
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        assertTrue(
            claimAndRecord(
                collectionId,
                ExecutionValidationMemoryStatus.Rejected(SHARED_TASK_ID, ValidationStrategy.SWE_BENCH, "does not build"),
            ),
        )

        val task = taskIn(collectionId)
        assertEquals(TaskStatus.FAILED, task.status)
        assertEquals(ValidationStrategy.SWE_BENCH, task.validationStrategy)
        assertNull(task.failToPass)
        assertNull(task.dockerFileContent)
        assertEquals(accepted, memoryRepo.findValidatedTask(SHARED_TASK_ID, ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `an acceptance of a task collected again replaces the shared acceptance`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        assertTrue(claimAndRecord(collectionId, testAcceptedOutcome(SHARED_TASK_ID, environment = Environment("FROM a"))))
        assertTrue(taskInstanceRepo.deleteTaskInstance(collectionId, SHARED_TASK_ID))
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val later = testAcceptedOutcome(SHARED_TASK_ID, environment = Environment("FROM b"))

        assertTrue(claimAndRecord(collectionId, later))

        assertEquals(TaskStatus.SUCCESS, taskIn(collectionId).status)
        assertEquals("FROM b", taskIn(collectionId).dockerFileContent)
        assertEquals(later, memoryRepo.findValidatedTask(SHARED_TASK_ID, ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `an outcome stores the content of the task as validated, but the results of the outcome`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val outcome = testAcceptedOutcome(SHARED_TASK_ID)
        val validated = taskItem(SHARED_TASK_ID, prNumber = 1).copy(
            url = "https://github.com/test-owner/test-repo",
            failToPass = listOf(TestSuite("NotTheOutcomes")),
        )

        recordAsWorker(collectionId, outcome, validated)

        val task = taskIn(collectionId)
        assertEquals("https://github.com/test-owner/test-repo", task.url)
        assertEquals(outcome.tests.failToPass, task.failToPass)
        assertEquals(TaskStatus.SUCCESS, task.status)
    }

    @Test
    fun `an outcome for a task the collection does not hold writes nothing`() = runTest {
        val collectionId = setUpCollection()

        val recorded = taskInstanceRepo.recordClaimedOutcome(collectionId, "no-such-batch", testAcceptedOutcome(SHARED_TASK_ID), OwnerScope.All)

        assertFalse(recorded)
        assertNull(memoryRepo.findValidatedTask(SHARED_TASK_ID, ValidationStrategy.SWE_BENCH))
    }

    // --- completeFromValidatedTasks -----------------------------------------------------

    @Test
    fun `pending tasks accepted before under the strategy are completed from that acceptance`() = runTest {
        val source = setUpCollection(tag = "source-tag")
        val target = setUpCollection()
        taskInstanceRepo.saveAll(source, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val accepted = testAcceptedOutcome(SHARED_TASK_ID)
        recordAsWorker(source, accepted)
        taskInstanceRepo.saveAll(target, listOf(taskItem(SHARED_TASK_ID, prNumber = 1), taskItem("never-validated", prNumber = 2)))
        val pending = taskInstanceRepo.findPendingIds(target, Int.MAX_VALUE)

        val completed = taskInstanceRepo.completeFromValidatedTasks(pending, ValidationStrategy.SWE_BENCH, CloneMethod.HTTP).completed

        assertEquals(1, completed.size)
        val inTarget = taskInstanceRepo.findByCollectionId(target, OwnerScope.All, page = Page.UNBOUNDED).associateBy { it.instanceId }
        assertEquals(TaskStatus.SUCCESS, inTarget.getValue(SHARED_TASK_ID).status)
        assertEquals(accepted.tests.failToPass, inTarget.getValue(SHARED_TASK_ID).failToPass)
        assertEquals(accepted.environment.dockerFileContent, inTarget.getValue(SHARED_TASK_ID).dockerFileContent)
        assertEquals(ValidationStrategy.SWE_BENCH, inTarget.getValue(SHARED_TASK_ID).validationStrategy)
        assertEquals(TaskStatus.PENDING, inTarget.getValue("never-validated").status)
    }

    @Test
    fun `a task completed from an acceptance gets the clone url of the run's clone method`() = runTest {
        val collectionId = setUpCollection()
        val task = taskItem(SHARED_TASK_ID, prNumber = 1).copy(
            httpUrl = "https://github.com/test-owner/test-repo.git",
            sshUrl = "git@github.com:test-owner/test-repo.git",
        )
        taskInstanceRepo.saveAll(collectionId, listOf(task))
        shareAcceptance(testAcceptedOutcome(SHARED_TASK_ID))

        taskInstanceRepo.completeFromValidatedTasks(
            taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE),
            ValidationStrategy.SWE_BENCH,
            CloneMethod.SSH,
        )

        assertEquals("git@github.com:test-owner/test-repo.git", taskIn(collectionId).url)
    }

    @Test
    fun `an acceptance under another strategy is not reused`() = runTest {
        val source = setUpCollection(tag = "source-tag")
        val target = setUpCollection()
        taskInstanceRepo.saveAll(source, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        recordAsWorker(source, testAcceptedOutcome(SHARED_TASK_ID, ValidationStrategy.BUILDABLE_CHECK))
        taskInstanceRepo.saveAll(target, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        val completed = taskInstanceRepo.completeFromValidatedTasks(
            taskInstanceRepo.findPendingIds(target, Int.MAX_VALUE),
            ValidationStrategy.SWE_BENCH,
            CloneMethod.HTTP,
        ).completed

        assertTrue(completed.isEmpty())
        assertEquals(TaskStatus.PENDING, taskIn(target).status)
    }

    @Test
    fun `a task no longer pending is not completed from an acceptance`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        shareAcceptance(testAcceptedOutcome(SHARED_TASK_ID))
        val pending = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)
        arrangeTaskStatus(collectionId, SHARED_TASK_ID, TaskStatus.RUNNING)

        val completed = taskInstanceRepo.completeFromValidatedTasks(pending, ValidationStrategy.SWE_BENCH, CloneMethod.HTTP).completed

        assertTrue(completed.isEmpty())
        assertEquals(TaskStatus.RUNNING, taskIn(collectionId).status)
    }

    @Test
    fun `a run that saves images reuses an acceptance without one only up to the bake`() = runTest {
        val source = setUpCollection(tag = "source-tag")
        val target = setUpCollection()
        taskInstanceRepo.saveAll(source, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val accepted = testAcceptedOutcome(SHARED_TASK_ID)
        acceptWithReport(source, accepted)
        taskInstanceRepo.saveAll(target, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        val pending = taskInstanceRepo.findPendingIds(target, Int.MAX_VALUE)

        val reuse = taskInstanceRepo.completeFromValidatedTasks(pending, ValidationStrategy.SWE_BENCH, CloneMethod.HTTP, needsImage = true)

        assertEquals(emptySet(), reuse.completed)
        assertEquals(pending.toSet(), reuse.waitingForBake)
        val waiting = taskIn(target)
        assertEquals(TaskStatus.PENDING, waiting.status)
        assertEquals(REPORT, waiting.executionValidationReport)
        assertEquals(accepted.environment.dockerFileContent, waiting.dockerFileContent)
        assertEquals(accepted.tests.failToPass, waiting.failToPass)
        assertEquals(SHARED_TASK_ID, claimIn(target, ValidationStage.IMAGE_BAKE)?.task?.instanceId)
    }

    @Test
    fun `a run that saves images completes a task whose acceptance has an image`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        shareAcceptance(testAcceptedOutcome(SHARED_TASK_ID, environment = Environment("FROM ubuntu:22.04", imageUrl = "registry/image:latest")))
        val pending = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)

        val reuse = taskInstanceRepo.completeFromValidatedTasks(pending, ValidationStrategy.SWE_BENCH, CloneMethod.HTTP, needsImage = true)

        assertEquals(pending.toSet(), reuse.completed)
        assertEquals(TaskStatus.SUCCESS, taskIn(collectionId).status)
        assertEquals("registry/image:latest", taskIn(collectionId).imageUrl)
    }

    @Test
    fun `a run that saves images validates again a task whose acceptance has neither an image nor a report`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))
        shareAcceptance(testAcceptedOutcome(SHARED_TASK_ID))
        val pending = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)

        val reuse = taskInstanceRepo.completeFromValidatedTasks(pending, ValidationStrategy.SWE_BENCH, CloneMethod.HTTP, needsImage = true)

        assertTrue(reuse.completed.isEmpty() && reuse.waitingForBake.isEmpty())
        assertEquals(TaskStatus.PENDING, taskIn(collectionId).status)
        assertEquals(SHARED_TASK_ID, claimIn(collectionId)?.task?.instanceId, "It waits for execution validation, from scratch")
    }

    @Test
    fun `an acceptance is shared with the report the stages saved on the task`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        acceptWithReport(collectionId, testAcceptedOutcome(SHARED_TASK_ID))

        val shared = transaction { selectSharedAcceptances(listOf(SHARED_TASK_ID), ValidationStrategy.SWE_BENCH).single() }
        assertEquals(REPORT, shared.report)
    }

    @Test
    fun `an acceptance whose report is not in the pipeline's shape is shared without one`() = runTest {
        val collectionId = setUpCollection()
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(SHARED_TASK_ID, prNumber = 1)))

        shareAcceptance(testAcceptedOutcome(SHARED_TASK_ID), report = buildJsonObject { put("actions", "not a list") })

        val shared = transaction { selectSharedAcceptances(listOf(SHARED_TASK_ID), ValidationStrategy.SWE_BENCH).single() }
        assertEquals(testAcceptedOutcome(SHARED_TASK_ID), shared.accepted)
        assertNull(shared.report)
    }

    /** Accepts the task as the stages do: execution validation saves its report, and the bake then records the outcome. */
    private suspend fun acceptWithReport(collectionId: String, accepted: ExecutionValidationMemoryStatus.Accepted) {
        val claimed = assertNotNull(claimIn(collectionId))
        assertTrue(taskInstanceRepo.saveStageResults(collectionId, claimed.batchId, claimed.task.copy(executionValidationReport = REPORT), OwnerScope.All))
        assertNotNull(taskInstanceRepo.claimNextTaskInstance(claimed.batchId, ValidationStage.DOCKERFILE_VALIDATION, scope = OwnerScope.All))
        assertTrue(taskInstanceRepo.recordClaimedOutcome(collectionId, claimed.batchId, accepted, OwnerScope.All))
    }

    // --- helpers ------------------------------------------------------------------------

    /** Puts the task in RUNNING in a batch, as a claim from it leaves it, and returns that batch. */
    private fun claimedBatch(collectionId: String, instanceId: String): String {
        val batch = "batch-$collectionId"
        putInBatch(collectionId, instanceId, batch)
        arrangeTaskStatus(collectionId, instanceId, TaskStatus.RUNNING)
        return batch
    }

    /** Records an outcome the way the worker that validated the task does: against the batch it claimed it from. */
    private suspend fun recordAsWorker(
        collectionId: String,
        outcome: ExecutionValidationMemoryStatus,
        validatedTask: TaskInstance? = null,
    ): Boolean = taskInstanceRepo.recordClaimedOutcome(
        collectionId = collectionId,
        batchId = claimedBatch(collectionId, outcome.taskInstanceId),
        outcome = outcome,
        scope = OwnerScope.All,
        validatedTask = validatedTask,
    )

    /** Like [recordAsWorker], but claims the task for real instead of forcing RUNNING, so only states a worker reaches are set up. */
    private suspend fun claimAndRecord(collectionId: String, outcome: ExecutionValidationMemoryStatus): Boolean {
        val claimed = assertNotNull(claimIn(collectionId))
        return taskInstanceRepo.recordClaimedOutcome(
            collectionId = collectionId,
            batchId = claimed.batchId,
            outcome = outcome,
            scope = OwnerScope.All,
        )
    }

    private suspend fun setUpCollection(tag: String = COLLECTION_TAG): String =
        collectionRepo.testCollection(tag, tester).id

    private suspend fun taskIn(collectionId: String): TaskInstance =
        taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).single()

    /** As a validation run does: puts the collection's unbatched PENDING tasks in its batch, which workers claim from. */
    private suspend fun batchOf(collectionId: String): String {
        val batch = "batch-$collectionId"
        val pending = taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE)
        if (pending.isNotEmpty()) taskInstanceRepo.assignBatchesAndBuilds(listOf(pending to batch), buildAssignments = emptyList())
        return batch
    }

    private suspend fun claimIn(collectionId: String, stage: ValidationStage = ValidationStage.EXECUTION_VALIDATION): Claimed? {
        val batch = batchOf(collectionId)
        return taskInstanceRepo.claimNextTaskInstance(batch, stage, scope = OwnerScope.All)?.let { Claimed(batch, it) }
    }

    /** A task a worker claimed, with the batch its writes name. */
    private data class Claimed(val batchId: String, val task: TaskInstance)

    private suspend fun setUpCollectionWithTasks(
        count: Int,
        presetName: String = PRESET_NAME,
        tag: String = COLLECTION_TAG,
    ): String {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = presetName), ownerId = tester.id, ownerEmail = tester.email)
        val collection = collectionRepo.testCollection(tag, tester)
        if (count > 0) {
            val items = (1..count).map { i -> taskItem(instanceId = "$presetName-$tag-task-$i", prNumber = i) }
            taskInstanceRepo.saveAll(collection.id, items)
        }
        return collection.id
    }

    private fun taskOfCollection(i: Int) = "$PRESET_NAME-$COLLECTION_TAG-task-$i"

    /** Puts task [i] in a batch of its own, whose one build is in [state]. */
    private suspend fun putInBatchWithBuild(collectionId: String, i: Int, state: BuildState, error: String? = null): Build {
        val batchId = "batch-of-task-$i"
        putInBatch(collectionId, taskOfCollection(i), batchId)
        val build = Build.queued("build-of-task-$i", "build-config", RUN_ID, batchId)
        buildRepo.create(build)
        buildRepo.transitionStatus(build.id, state, error, OwnerScope.All)
        return build
    }

    private fun dbIdOf(instanceId: String): String = transaction {
        TaskInstancesTable.selectAll()
            .where { TaskInstancesTable.taskInstanceId eq instanceId }
            .single()[TaskInstancesTable.id]
    }

    private fun batchIdOf(taskDbId: String): String? = transaction {
        TaskInstancesTable.selectAll()
            .where { TaskInstancesTable.id eq taskDbId }
            .single()[TaskInstancesTable.batchId]
    }

    private fun instanceIdOf(taskDbId: String): String = transaction {
        TaskInstancesTable.selectAll()
            .where { TaskInstancesTable.id eq taskDbId }
            .single()[TaskInstancesTable.taskInstanceId]
    }

    private fun batchIdsOfRun(runId: String): Set<String> = transaction {
        ValidationBatchesTable.selectAll()
            .where { ValidationBatchesTable.pipelineRunId eq runId }
            .map { it[ValidationBatchesTable.id] }
            .toSet()
    }

    private fun taskItem(instanceId: String, prNumber: Int) = TaskInstance(
        instanceId = instanceId,
        changeId = prNumber.toString(),
        repo = "test-owner/test-repo",
        baseCommit = "base-sha-$prNumber",
        patch = "diff --git a/F.kt b/F.kt",
        problemStatement = "Test problem",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        isCommit = false,
        status = TaskStatus.PENDING,
        version = null,
    )
}

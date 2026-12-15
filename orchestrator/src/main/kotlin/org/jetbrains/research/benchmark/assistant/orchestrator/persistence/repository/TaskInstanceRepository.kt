package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidationBatchesTable
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.exists
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.countDistinct
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstanceSummary
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.not
import org.jetbrains.exposed.v1.core.notExists
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.TaskInstanceStats
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.*
import org.slf4j.LoggerFactory
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Tasks as the collections holding them see them: each collection has its own row for a task,
 * which nothing done to another collection's row changes. Every method here only reads or writes
 * those rows; what to write is decided by the caller.
 */
class TaskInstanceRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {

    private val logger = LoggerFactory.getLogger(TaskInstanceRepository::class.java)

    /**
     * Names no collection, so the task comes as the collection within [scope] that touched it last
     * holds it. Callers that care about one collection read it through [findByCollectionId].
     */
    suspend fun findByTaskInstanceId(taskInstanceId: String, scope: OwnerScope): TaskInstance? = dbQuery {
        taskInstancesWithRelations().selectAll()
            .where { (TaskInstancesTable.taskInstanceId eq taskInstanceId) and collectionWithin(scope) }
            .orderBy(TaskInstancesTable.updatedAt, SortOrder.DESC)
            .limit(1)
            .map { it.toTaskInstance() }
            .singleOrNull()
    }

    /** Whether [collectionId] holds the task, in any state. */
    suspend fun existsInCollection(collectionId: String, taskInstanceId: String, scope: OwnerScope): Boolean = dbQuery {
        !TaskInstancesTable.select(TaskInstancesTable.id)
            .where { inCollection(collectionId, scope, status = null) and (TaskInstancesTable.taskInstanceId eq taskInstanceId) }
            .empty()
    }

    /** Those of [taskInstanceIds] the collection holds, in any state. */
    suspend fun findInstanceIdsInCollection(collectionId: String, taskInstanceIds: Collection<String>, scope: OwnerScope): Set<String> =
        dbQuery {
            TaskInstancesTable.select(TaskInstancesTable.taskInstanceId)
                .where { inCollection(collectionId, scope, status = null) and (TaskInstancesTable.taskInstanceId inList taskInstanceIds) }
                .mapTo(mutableSetOf()) { it[TaskInstancesTable.taskInstanceId] }
        }

    suspend fun findByBatchId(
        batchId: String,
        scope: OwnerScope,
        status: TaskStatus? = null,
        page: Page,
    ): List<TaskInstance> = dbQuery {
        taskInstancesWithRelations().selectAll()
            .where { inBatch(batchId, scope, status) }
            .paged(page)
            .map { it.toTaskInstance() }
    }

    suspend fun findByCollectionId(
        collectionId: String,
        scope: OwnerScope,
        status: TaskStatus? = null,
        page: Page,
    ): List<TaskInstance> = dbQuery {
        taskInstancesWithRelations().selectAll()
            .where { inCollection(collectionId, scope, status) }
            .paged(page)
            .map { it.toTaskInstance() }
    }

    /**
     * Keyset page: up to [limit] rows with instance id > [after], or from the start if null.
     * Unlike an offset, it never repeats or skips rows when the set changes between reads.
     */
    suspend fun findByCollectionIdAfter(
        collectionId: String,
        scope: OwnerScope,
        status: TaskStatus?,
        after: String?,
        limit: Int,
    ): List<TaskInstance> = dbQuery {
        val inSet = inCollection(collectionId, scope, status)
        taskInstancesWithRelations().selectAll()
            .where { if (after == null) inSet else inSet and (TaskInstancesTable.taskInstanceId greater after) }
            .orderBy(TaskInstancesTable.taskInstanceId)
            .limit(limit)
            .map { it.toTaskInstance() }
    }

    suspend fun summariesByBatchId(
        batchId: String, scope: OwnerScope, status: TaskStatus?, page: Page,
    ): List<TaskInstanceSummary> = dbQuery {
        summaries(inBatch(batchId, scope, status), page)
    }

    suspend fun summariesByCollectionId(
        collectionId: String, scope: OwnerScope, status: TaskStatus?, page: Page,
    ): List<TaskInstanceSummary> = dbQuery {
        summaries(inCollection(collectionId, scope, status), page)
    }

    /** The collection's tasks a new validation run may take (see [pendingForNewRun]). */
    suspend fun validationCandidateSummaries(collectionId: String, scope: OwnerScope, page: Page): List<TaskInstanceSummary> =
        dbQuery {
            summaries(validationCandidate(collectionId, scope), page)
        }

    suspend fun summariesBySearchRunId(
        searchRunId: String, scope: OwnerScope, status: TaskStatus?, page: Page,
    ): List<TaskInstanceSummary> = dbQuery {
        summaries(foundBy(searchRunId, scope, status), page)
    }

    // Select only table fields: never materialize patches or join environment/commit data for the UI.
    private fun summaries(predicate: Op<Boolean>, page: Page): List<TaskInstanceSummary> =
        TaskInstancesTable.select(
            TaskInstancesTable.taskInstanceId,
            TaskInstancesTable.repo,
            TaskInstancesTable.changeId,
            TaskInstancesTable.isCommit,
            TaskInstancesTable.status,
        ).where { predicate }.paged(page).map { row ->
            TaskInstanceSummary(
                instanceId = row[TaskInstancesTable.taskInstanceId],
                repo = row[TaskInstancesTable.repo],
                changeId = row[TaskInstancesTable.changeId],
                isCommit = row[TaskInstancesTable.isCommit],
                status = TaskStatus.valueOf(row[TaskInstancesTable.status]),
            )
        }

    /**
     * Every join key is a primary key, so this cannot multiply rows. Joining is what keeps
     * [toTaskInstance] from running extra queries for each row it maps.
     */
    private fun taskInstancesWithRelations() = TaskInstancesTable
        .join(RepositoriesTable, JoinType.LEFT, TaskInstancesTable.repo, RepositoriesTable.repo)
        .join(CommitsTable, JoinType.LEFT, TaskInstancesTable.baseCommitId, CommitsTable.id)

    /** Ordered even when unbounded: without it a page is an arbitrary slice of the result set. */
    private fun Query.paged(page: Page): Query {
        orderBy(TaskInstancesTable.taskInstanceId)
        page.limit?.let { limit(it).offset(page.offset.toLong()) }
        return this
    }

    // Counted in SQL, not as the size of a findBy*: rows carry full patches and this is polled in a loop.
    suspend fun countByBatchId(batchId: String, scope: OwnerScope, status: TaskStatus? = null): Long = dbQuery {
        TaskInstancesTable.selectAll().where { inBatch(batchId, scope, status) }.count()
    }

    suspend fun countByCollectionId(collectionId: String, scope: OwnerScope, status: TaskStatus? = null): Long = dbQuery {
        TaskInstancesTable.selectAll().where { inCollection(collectionId, scope, status) }.count()
    }

    suspend fun countValidationCandidates(collectionId: String, scope: OwnerScope): Long = dbQuery {
        TaskInstancesTable.selectAll().where { validationCandidate(collectionId, scope) }.count()
    }

    /** Each repository once, sorted. */
    suspend fun repositoriesByCollectionId(collectionId: String, scope: OwnerScope, status: TaskStatus? = null): List<String> = dbQuery {
        TaskInstancesTable.select(TaskInstancesTable.repo)
            .where { inCollection(collectionId, scope, status) }
            .withDistinct()
            .orderBy(TaskInstancesTable.repo)
            .map { it[TaskInstancesTable.repo] }
    }

    suspend fun countBySearchRunId(searchRunId: String, scope: OwnerScope, status: TaskStatus? = null): Long = dbQuery {
        TaskInstancesTable.selectAll().where { foundBy(searchRunId, scope, status) }.count()
    }

    suspend fun statsByBatchId(batchId: String, scope: OwnerScope): TaskInstanceStats = dbQuery {
        statsFor(inBatch(batchId, scope, status = null))
    }

    suspend fun statsByCollectionId(collectionId: String, scope: OwnerScope): TaskInstanceStats = dbQuery {
        statsFor(inCollection(collectionId, scope, status = null))
    }

    suspend fun statsBySearchRunId(searchRunId: String, scope: OwnerScope): TaskInstanceStats = dbQuery {
        statsFor(foundBy(searchRunId, scope, status = null))
    }

    /** Two aggregates instead of the rows themselves: callers only ever wanted the tallies. */
    private fun statsFor(predicate: Op<Boolean>): TaskInstanceStats {
        val perStatus = TaskInstancesTable.status
        val tally = TaskInstancesTable.id.count()
        val counts = TaskInstancesTable
            .select(perStatus, tally)
            .where { predicate }
            .groupBy(perStatus)
            .associate { it[perStatus] to it[tally] }

        val distinctRepos = TaskInstancesTable.repo.countDistinct()
        val projects = TaskInstancesTable
            .select(distinctRepos)
            .where { predicate }
            .first()[distinctRepos]

        return TaskInstanceStats(
            pending = counts[TaskStatus.PENDING.name] ?: 0,
            running = counts[TaskStatus.RUNNING.name] ?: 0,
            success = counts[TaskStatus.SUCCESS.name] ?: 0,
            failed = counts[TaskStatus.FAILED.name] ?: 0,
            projects = projects,
        )
    }

    private fun inBatch(batchId: String, scope: OwnerScope, status: TaskStatus?): Op<Boolean> =
        scopedMatch(TaskInstancesTable.batchId eq batchId, scope, status)

    /**
     * The tasks waiting for [stage]. A stage's results are what tells where a task is: execution validation saves the
     * report, and Dockerfile validation the Dockerfile.
     */
    private fun atStage(stage: ValidationStage): Op<Boolean> {
        val hasDockerfile = TaskInstancesTable.dockerFileContent.isNotNull()
        return when (stage) {
            ValidationStage.EXECUTION_VALIDATION -> TaskInstancesTable.executionValidationReport.isNull()
            ValidationStage.DOCKERFILE_VALIDATION -> TaskInstancesTable.executionValidationReport.isNotNull() and not(hasDockerfile)
            ValidationStage.IMAGE_BAKE -> TaskInstancesTable.executionValidationReport.isNotNull() and hasDockerfile
        }
    }

    private fun inCollection(collectionId: String, scope: OwnerScope, status: TaskStatus?): Op<Boolean> =
        scopedMatch(TaskInstancesTable.collectionId eq collectionId, scope, status)

    private fun validationCandidate(collectionId: String, scope: OwnerScope): Op<Boolean> =
        pendingForNewRun(collectionId, among = null) and collectionWithin(scope)

    private fun foundBy(searchRunId: String, scope: OwnerScope, status: TaskStatus?): Op<Boolean> =
        scopedMatch(TaskInstancesTable.searchRunId eq searchRunId, scope, status)

    private fun scopedMatch(match: Op<Boolean>, scope: OwnerScope, status: TaskStatus?): Op<Boolean> {
        val visibleMatch = match and collectionWithin(scope)
        return if (status != null) visibleMatch and (TaskInstancesTable.status eq status.name) else visibleMatch
    }

    /**
     * A task belongs to whoever owns its collection: the guard restricts to tasks whose
     * collection is within [scope]. A subquery (not a join) so it also works in UPDATE
     * statements and in the claim loop.
     */
    private fun collectionWithin(scope: OwnerScope): Op<Boolean> = when (scope) {
        OwnerScope.All -> Op.TRUE
        is OwnerScope.Owners -> TaskInstancesTable.collectionId inSubQuery
            CollectionsTable.select(CollectionsTable.id).where { CollectionsTable.ownerId inList scope.ownerIds }
    }

    /**
     * Returns the IDs of up to [limit] task instances in the given collection that a new run may take
     * (see [pendingForNewRun]). With [among], only those of the task instances it names.
     */
    suspend fun findPendingIds(collectionId: String, limit: Int, among: Collection<String>? = null): List<String> = dbQuery {
        TaskInstancesTable
            .selectAll()
            .where { pendingForNewRun(collectionId, among) }
            .limit(limit)
            .map { it[TaskInstancesTable.id] }
    }

    /**
     * Creates batches of [runId] holding up to [batchSizes] of the collection's tasks a new run may take
     * (see [pendingForNewRun]), filled in order, and returns each batch's id with its task IDs. A batch no task
     * is left for is not created: fewer tasks may be pending now than when the sizes were planned.
     *
     * The tasks closest to done are taken first, those waiting only for their image bake before those waiting for
     * Dockerfile validation, so a run capped below what is pending spends its builds on the cheapest work.
     *
     * Picking, creating and assigning share one transaction, and the picked rows are locked with SKIP
     * LOCKED, so two runs started on the collection at the same moment take different tasks. Picking
     * first and assigning later let the second run overwrite the first one's batch ids, leaving its builds idle.
     *
     * With [among], only those of the task instances it names: one another run holds or locks is left out.
     */
    suspend fun createBatchesWithPendingTasks(
        runId: String,
        collectionId: String,
        batchSizes: List<Int>,
        among: Collection<String>? = null,
    ): Map<String, List<String>> = dbQuery {
        val taskIds = TaskInstancesTable
            .selectAll()
            .where { pendingForNewRun(collectionId, among) }
            // Stages save their results in this order, so a saved result sorts its task ahead (see atStage).
            .orderBy(
                TaskInstancesTable.executionValidationReport.isNull() to SortOrder.ASC,
                TaskInstancesTable.dockerFileContent.isNull() to SortOrder.ASC,
            )
            .limit(batchSizes.sum())
            .forUpdate(ForUpdateOption.PostgreSQL.ForUpdate(ForUpdateOption.PostgreSQL.MODE.SKIP_LOCKED))
            .map { it[TaskInstancesTable.id] }
        val now = Clock.System.now()
        splitInOrder(taskIds, batchSizes).withIndex().associate { (index, batchTaskIds) ->
            val batchId = UUID.randomUUID().toString()
            ValidationBatchesTable.insert {
                it[ValidationBatchesTable.id] = batchId
                it[pipelineRunId] = runId
                it[batchIndex] = index
                it[createdAt] = now
                it[updatedAt] = now
            }
            TaskInstancesTable.update({ TaskInstancesTable.id inList batchTaskIds }) {
                it[TaskInstancesTable.batchId] = batchId
                it[updatedAt] = now
            }
            batchId to batchTaskIds
        }
    }

    private fun splitInOrder(taskIds: List<String>, sizes: List<Int>): List<List<String>> {
        var start = 0
        return sizes.mapNotNull { size ->
            val end = (start + size).coerceAtMost(taskIds.size)
            taskIds.subList(start.coerceAtMost(end), end).takeIf { it.isNotEmpty() }.also { start += size }
        }
    }

    /**
     * A PENDING task that no batch holds, or whose batch's newest build stopped or failed. Taking the
     * second kind moves the task out of that batch, so the run it came from no longer resumes it.
     * A batch with no build yet belongs to a run that is still launching it, so its tasks stay put.
     */
    private fun pendingForNewRun(collectionId: String, among: Collection<String>?): Op<Boolean> {
        val pending = (TaskInstancesTable.collectionId eq collectionId) and
                (TaskInstancesTable.status eq TaskStatus.PENDING.name) and
                (TaskInstancesTable.batchId.isNull() or exists(unfinishedNewestBuildOfTaskBatch()))
        return if (among != null) pending and (TaskInstancesTable.taskInstanceId inList among) else pending
    }

    private fun unfinishedNewestBuildOfTaskBatch(): Query =
        BuildsTable.select(BuildsTable.id).where {
            (BuildsTable.validationBatchId eq TaskInstancesTable.batchId) and
                notExists(newerAttemptOfSameBatch()) and
                buildEndedUnfinished()
        }

    /**
     * For each batch assignment in [batchAssignments], sets batchId on the listed tasks
     * (status stays PENDING so workers can claim them via [claimNextTaskInstance]),
     * then for each build assignment in [buildAssignments], sets the teamCityBuildId.
     * All updates run in a single transaction.
     */
    suspend fun assignBatchesAndBuilds(
        batchAssignments: List<Pair<List<String>, String>>,
        buildAssignments: List<Pair<List<String>, String>>,
    ) = dbQuery {
        val now = Clock.System.now()
        for ((taskIds, batchId) in batchAssignments) {
            if (taskIds.isEmpty()) continue
            TaskInstancesTable.update({ TaskInstancesTable.id inList taskIds }) {
                it[TaskInstancesTable.batchId] = batchId
                it[updatedAt] = now
            }
        }
        for ((taskIds, buildId) in buildAssignments) {
            if (taskIds.isEmpty()) continue
            TaskInstancesTable.update({ TaskInstancesTable.id inList taskIds }) {
                it[teamCityBuildId] = buildId
                it[updatedAt] = now
            }
        }
    }

    /**
     * Atomically claims the next PENDING task in [batchId] that waits for [stage], moving it to RUNNING.
     * Returns the claimed item, or null if no such task remains or the claiming [buildId] has ended.
     */
    suspend fun claimNextTaskInstance(batchId: String, stage: ValidationStage, buildId: String? = null, scope: OwnerScope): TaskInstance? =
        claimNextPendingMatching((TaskInstancesTable.batchId eq batchId) and collectionWithin(scope) and atStage(stage), buildId)

    /**
     * Concurrency: a single transaction selects one candidate id matching [scope] in PENDING state,
     * then updates it with a status guard. If a second worker observes the same id, its UPDATE
     * matches 0 rows and we loop to pick a new candidate.
     *
     * With a [buildId] the claim is tied to that TeamCity build: it succeeds only while the build is
     * QUEUED or RUNNING, checked in the same UPDATE, and records the task as the build's. A build that
     * BenchRoom has recorded as ended (a stop, say, before TeamCity killed the agent) therefore cannot
     * take another task. A stop racing a claim is safe either way: the stop's reset of the build's
     * RUNNING tasks waits for the claim's row lock and then sees the claimed task.
     */
    private suspend fun claimNextPendingMatching(scope: Op<Boolean>, buildId: String?): TaskInstance? = dbQuery {
        val now = Clock.System.now()
        var attempts = 0
        while (true) {
            if (buildId != null && !isBuildLive(buildId)) return@dbQuery null
            val candidateId = TaskInstancesTable
                .selectAll()
                .where { scope and (TaskInstancesTable.status eq TaskStatus.PENDING.name) }
                .limit(1)
                .map { it[TaskInstancesTable.id] }
                .singleOrNull() ?: return@dbQuery null

            val pendingCandidate = (TaskInstancesTable.id eq candidateId) and
                    (TaskInstancesTable.status eq TaskStatus.PENDING.name)
            val updated = TaskInstancesTable.update({
                if (buildId == null) pendingCandidate else pendingCandidate and exists(liveBuild(buildId))
            }) {
                it[status] = TaskStatus.RUNNING.name
                if (buildId != null) it[teamCityBuildId] = buildId
                it[updatedAt] = now
            }
            if (updated == 1) {
                return@dbQuery taskInstancesWithRelations().selectAll()
                    .where { TaskInstancesTable.id eq candidateId }
                    .single()
                    .toTaskInstance()
            }
            // Otherwise another worker won the race (or the build just ended, which the next round
            // sees); loop and pick a new candidate.
            attempts++
            if (attempts % CLAIM_LOOP_WARN_THRESHOLD == 0) {
                logger.warn(
                    "claimNextPendingMatching lost the race $attempts times in a row for scope=$scope; still retrying"
                )
            }
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    private fun liveBuild(buildId: String) = BuildsTable.select(BuildsTable.id).where {
        (BuildsTable.id eq buildId) and
            (BuildsTable.status inList listOf(BuildState.QUEUED.name, BuildState.RUNNING.name))
    }

    private fun isBuildLive(buildId: String): Boolean = !liveBuild(buildId).empty()

    /**
     * Hands the tasks a build had claimed back to the queue once that build can no longer finish them,
     * so a restarted or resumed build picks them up again. Returns how many were reset.
     */
    suspend fun resetRunningTasksOfBuild(buildId: String, scope: OwnerScope): Int = dbQuery {
        TaskInstancesTable.update({
            (TaskInstancesTable.teamCityBuildId eq buildId) and
                (TaskInstancesTable.status eq TaskStatus.RUNNING.name) and
                collectionWithin(scope)
        }) {
            it[status] = TaskStatus.PENDING.name
            it[updatedAt] = Clock.System.now()
        }
    }

    /** Takes the build's PENDING tasks out of its batch, back into the pool any later run of the collection takes from. */
    suspend fun releasePendingTasksOfBuild(buildId: String, scope: OwnerScope): Int = dbQuery {
        TaskInstancesTable.update({
            (TaskInstancesTable.teamCityBuildId eq buildId) and
                (TaskInstancesTable.status eq TaskStatus.PENDING.name) and
                collectionWithin(scope)
        }) {
            it[batchId] = null
            it[teamCityBuildId] = null
            it[updatedAt] = Clock.System.now()
        }
    }

    /**
     * Records [buildId] as the build of the PENDING tasks still in [batchId]. A restart calls this once TeamCity has
     * triggered its build, and a new run may have taken some of the batch's tasks meanwhile. Recorded on those, the
     * restart's build would release them from the new run's batch when it succeeded without them.
     */
    suspend fun assignBuildToPendingTasksOfBatch(batchId: String, buildId: String, scope: OwnerScope): Int = dbQuery {
        TaskInstancesTable.update({
            (TaskInstancesTable.batchId eq batchId) and
                (TaskInstancesTable.status eq TaskStatus.PENDING.name) and
                collectionWithin(scope)
        }) {
            it[teamCityBuildId] = buildId
            it[updatedAt] = Clock.System.now()
        }
    }

    suspend fun findPendingIdsInBatch(batchId: String, scope: OwnerScope): List<String> = dbQuery {
        TaskInstancesTable
            .select(TaskInstancesTable.id)
            .where {
                (TaskInstancesTable.batchId eq batchId) and
                    (TaskInstancesTable.status eq TaskStatus.PENDING.name) and
                    collectionWithin(scope)
            }
            .map { it[TaskInstancesTable.id] }
    }

    suspend fun resetBatchAssignments(batchIds: List<String>) = dbQuery {
        val now = Clock.System.now()
        TaskInstancesTable.update({ TaskInstancesTable.batchId inList batchIds }) {
            it[batchId] = null
            it[updatedAt] = now
        }
    }

    /**
     * Saves uploaded task instances into [collectionId], each starting PENDING. A task the collection
     * already holds is kept as it is, so it stays credited to the search run that found it first.
     * Returns how many tasks were written.
     */
    suspend fun saveAll(collectionId: String, items: List<TaskInstance>, searchRunId: String? = null): Int = dbQuery {
        val now = Clock.System.now()
        val uniqueItems = items.distinctBy { it.instanceId }
        val existingIds = fetchExistingInstanceIds(collectionId, uniqueItems.map { it.instanceId })

        val newItems = uniqueItems.filter { it.instanceId !in existingIds }
        newItems.forEach { insertTaskInstance(collectionId, searchRunId, it, now) }
        newItems.size
    }

    /**
     * Removes the collection's copy of the task, whatever its status, batch or build. Its shared
     * acceptance stays: the collection owned none of it. Returns false when the collection does not hold it.
     */
    suspend fun deleteTaskInstance(collectionId: String, taskInstanceId: String): Boolean = dbQuery {
        TaskInstancesTable.deleteWhere { taskInCollection(collectionId, taskInstanceId) } == 1
    }

    /**
     * The task a worker claimed from [batchId], while it still holds it. A task removed from its collection and found
     * again joins a batch only when a later run starts, which makes new batches, so an old worker's write misses it.
     */
    private fun claimedIn(batchId: String): Op<Boolean> =
        (TaskInstancesTable.batchId eq batchId) and (TaskInstancesTable.status eq TaskStatus.RUNNING.name)

    private fun insertRepository(item: TaskInstance) {
        RepositoriesTable.insertIgnore {
            it[repo] = item.repo
            it[httpUrl] = item.httpUrl
            it[sshUrl] = item.sshUrl
        }
    }

    private fun insertCommitIfAbsent(repo: String, sha: String): String {
        val existing = CommitsTable.selectAll()
            .where { (CommitsTable.repo eq repo) and (CommitsTable.sha eq sha) }
            .map { it[CommitsTable.id] }
            .singleOrNull()
        if (existing != null) return existing

        val newId = UUID.randomUUID().toString()
        CommitsTable.insertIgnore {
            it[CommitsTable.id] = newId
            it[CommitsTable.repo] = repo
            it[CommitsTable.sha] = sha
        }
        return CommitsTable.selectAll()
            .where { (CommitsTable.repo eq repo) and (CommitsTable.sha eq sha) }
            .map { it[CommitsTable.id] }
            .single()
    }

    private fun insertPullRequestIfAbsent(repo: String, changeId: String): String {
        val prNumber = changeId.toIntOrNull() ?: 0
        val existing = PullRequestsTable.selectAll()
            .where {
                (PullRequestsTable.repo eq repo) and
                        (PullRequestsTable.number eq prNumber)
            }
            .map { it[PullRequestsTable.id] }
            .singleOrNull()
        if (existing != null) return existing

        val newId = UUID.randomUUID().toString()
        PullRequestsTable.insertIgnore {
            it[PullRequestsTable.id] = newId
            it[PullRequestsTable.repo] = repo
            it[PullRequestsTable.number] = prNumber
            it[PullRequestsTable.url] = ""
        }
        return PullRequestsTable.selectAll()
            .where {
                (PullRequestsTable.repo eq repo) and
                        (PullRequestsTable.number eq prNumber)
            }
            .map { it[PullRequestsTable.id] }
            .single()
    }

    private fun fetchExistingInstanceIds(collectionId: String, instanceIds: List<String>): Set<String> =
        TaskInstancesTable
            .select(TaskInstancesTable.taskInstanceId)
            .where {
                (TaskInstancesTable.collectionId eq collectionId) and
                        (TaskInstancesTable.taskInstanceId inList instanceIds)
            }
            .mapTo(mutableSetOf()) { it[TaskInstancesTable.taskInstanceId] }

    private fun taskInCollection(collectionId: String, taskInstanceId: String): Op<Boolean> =
        (TaskInstancesTable.collectionId eq collectionId) and (TaskInstancesTable.taskInstanceId eq taskInstanceId)

    private fun insertTaskInstance(collectionId: String, searchRunId: String?, item: TaskInstance, now: Instant) {
        TaskInstancesTable.insert {
            it[id] = UUID.randomUUID().toString()
            it[taskInstanceId] = item.instanceId
            it[TaskInstancesTable.collectionId] = collectionId
            it[TaskInstancesTable.searchRunId] = searchRunId
            applyCodeChange(it, item)
            it[status] = TaskStatus.PENDING.name
            it[attempt] = item.attempt
            it[TaskInstancesTable.createdAt] = now
            applyMutableFields(it, item, now)
        }
    }

    /** The code change a task stems from: the repository, its pull request or commit, and the base commit. */
    private fun applyCodeChange(builder: UpdateBuilder<*>, item: TaskInstance) {
        insertRepository(item)
        val (commitId, pullRequestId) = resolveCommitAndPullRequest(item)
        builder[TaskInstancesTable.repo] = item.repo
        builder[TaskInstancesTable.commitId] = commitId
        builder[TaskInstancesTable.pullRequestId] = pullRequestId
        builder[TaskInstancesTable.baseCommitId] = insertCommitIfAbsent(item.repo, item.baseCommit)
    }

    private fun applyMutableFields(
        builder: UpdateBuilder<*>,
        item: TaskInstance,
        now: Instant,
    ) {
        builder[TaskInstancesTable.issueNumbers] = item.issueNumbers
        builder[TaskInstancesTable.changeId] = item.changeId
        builder[TaskInstancesTable.isCommit] = item.isCommit ?: false
        builder[TaskInstancesTable.codePatch] = item.patch
        builder[TaskInstancesTable.testPatch] = item.testPatch
        builder[TaskInstancesTable.problemStatement] = item.problemStatement
        builder[TaskInstancesTable.hintsText] = item.hintsText
        builder[TaskInstancesTable.tags] = item.tags
        builder[TaskInstancesTable.validationStrategy] = item.validationStrategy?.name
        builder[TaskInstancesTable.failToPassTestSuitesJson] = item.failToPass
        builder[TaskInstancesTable.passToPassTestSuitesJson] = item.passToPass
        builder[TaskInstancesTable.dockerFileContent] = item.dockerFileContent
        builder[TaskInstancesTable.imageUrl] = item.imageUrl
        builder[TaskInstancesTable.postCloneScript] = item.postCloneScript
        builder[TaskInstancesTable.postCloneScriptName] = item.postCloneScriptName
        // Only set, never cleared: the final save of a baked task carries no report, and a run that stops after it
        // resumes at the bake, which needs the report's base image.
        item.executionValidationReport?.let { builder[TaskInstancesTable.executionValidationReport] = it }
        builder[TaskInstancesTable.version] = item.version
        builder[TaskInstancesTable.repoUrl] = item.url
        builder[TaskInstancesTable.codeChangeCreatedAt] = item.createdAt
        builder[TaskInstancesTable.updatedAt] = now
    }

    /**
     * Moves the claimed task to [newStatus]. The transition applies only while the task is still RUNNING in [batchId],
     * the batch the worker claimed it from; returns false, writing nothing, otherwise.
     */
    suspend fun updateClaimedStatus(
        collectionId: String,
        taskInstanceId: String,
        batchId: String,
        newStatus: TaskStatus,
        scope: OwnerScope,
        newAttemptNumber: Int? = null,
    ): Boolean = dbQuery {
        val now = Clock.System.now()
        val updated = TaskInstancesTable.update({
            taskInCollection(collectionId, taskInstanceId) and collectionWithin(scope) and claimedIn(batchId)
        }) {
            it[status] = newStatus.name
            if (newAttemptNumber != null) it[attempt] = newAttemptNumber
            it[updatedAt] = now
        }
        updated == 1
    }

    /** Overwrites the content and results of the tasks [collectionId] holds; status is not affected. */
    suspend fun updateAll(collectionId: String, items: List<TaskInstance>, scope: OwnerScope): Int = dbQuery {
        val now = Clock.System.now()
        items.sumOf { item ->
            TaskInstancesTable.update({ taskInCollection(collectionId, item.instanceId) and collectionWithin(scope) }) {
                applyCodeChange(it, item)
                applyMutableFields(it, item, now)
            }
        }
    }

    /**
     * Stores what validating the claimed task produced, in one transaction: the task's status, strategy and
     * results, its [validatedTask] content when given, and for an acceptance also the copy shared through
     * [ValidatedTasksTable]. A rejection clears the task's results, but leaves the shared copy of an earlier
     * acceptance. Returns false, writing nothing, when the task is no longer RUNNING in [batchId].
     */
    suspend fun recordClaimedOutcome(
        collectionId: String,
        batchId: String,
        outcome: ExecutionValidationMemoryStatus,
        scope: OwnerScope,
        validatedTask: TaskInstance? = null,
    ): Boolean = dbQuery {
        val now = Clock.System.now()
        val updated = TaskInstancesTable.update({
            taskInCollection(collectionId, outcome.taskInstanceId) and collectionWithin(scope) and claimedIn(batchId)
        }) {
            if (validatedTask != null) {
                applyCodeChange(it, validatedTask)
                applyMutableFields(it, validatedTask, now)
            }
            // After the content, so the results are the outcome's whatever the task carried.
            applyOutcome(it, outcome)
            it[updatedAt] = now
        }
        if (updated == 1 && outcome is ExecutionValidationMemoryStatus.Accepted) {
            // The report the stages saved on the task, which the outcome itself doesn't carry.
            val report = TaskInstancesTable.select(TaskInstancesTable.executionValidationReport)
                .where { taskInCollection(collectionId, outcome.taskInstanceId) }
                .single()[TaskInstancesTable.executionValidationReport]
            upsertValidatedTask(outcome, report, now)
        }
        updated == 1
    }

    /**
     * Takes over the shared results of an acceptance under [validationStrategy] for those of the
     * PENDING tasks [taskIds] (row ids, as [findPendingIds] returns them) that have one. Each also gets
     * the clone URL validating it with [cloneMethod] would have chosen.
     *
     * A task is marked SUCCESS with those results, unless the run [needsImage] and the acceptance has
     * none, as when it was made by a run that saved no image. Such a task gets the results and the
     * report instead and stays PENDING, so it waits for the image bake only. An acceptance without a
     * report cannot be baked from, and leaves its task to be validated again.
     */
    suspend fun completeFromValidatedTasks(
        taskIds: List<String>,
        validationStrategy: ValidationStrategy,
        cloneMethod: CloneMethod,
        needsImage: Boolean = false,
    ): ValidatedTaskReuse = dbQuery {
        if (taskIds.isEmpty()) return@dbQuery ValidatedTaskReuse(emptySet(), emptySet())
        val now = Clock.System.now()
        val pendingTasks = TaskInstancesTable
            .join(RepositoriesTable, JoinType.LEFT, TaskInstancesTable.repo, RepositoriesTable.repo)
            .select(TaskInstancesTable.id, TaskInstancesTable.taskInstanceId, RepositoriesTable.httpUrl, RepositoriesTable.sshUrl)
            .where { (TaskInstancesTable.id inList taskIds) and (TaskInstancesTable.status eq TaskStatus.PENDING.name) }
            .associateBy { it[TaskInstancesTable.taskInstanceId] }
        val completed = mutableSetOf<String>()
        val waitingForBake = mutableSetOf<String>()
        for ((accepted, report) in selectSharedAcceptances(pendingTasks.keys.toList(), validationStrategy)) {
            val bakeOnly = needsImage && accepted.environment.imageUrl == null
            if (bakeOnly && report == null) continue
            val task = pendingTasks.getValue(accepted.taskInstanceId)
            val cloneUrl = when (cloneMethod) {
                CloneMethod.HTTP -> task[RepositoriesTable.httpUrl]
                CloneMethod.SSH -> task[RepositoriesTable.sshUrl]
            }
            val updated = TaskInstancesTable.update({
                (TaskInstancesTable.id eq task[TaskInstancesTable.id]) and (TaskInstancesTable.status eq TaskStatus.PENDING.name)
            }) {
                applyOutcome(it, accepted)
                if (bakeOnly) {
                    // With a report and a Dockerfile, the task waits for the image bake: see atStage.
                    it[status] = TaskStatus.PENDING.name
                    it[attempt] = 0
                    it[executionValidationReport] = report
                }
                if (cloneUrl != null) it[repoUrl] = cloneUrl
                it[updatedAt] = now
            }
            if (updated == 1) (if (bakeOnly) waitingForBake else completed) += task[TaskInstancesTable.id]
        }
        ValidatedTaskReuse(completed, waitingForBake)
    }

    /**
     * What a run took over from earlier acceptances: the tasks it [completed], and those that [waitingForBake] only, as
     * their acceptance has no image. Both are row ids.
     */
    data class ValidatedTaskReuse(val completed: Set<String>, val waitingForBake: Set<String>)

    private fun applyOutcome(builder: UpdateBuilder<*>, outcome: ExecutionValidationMemoryStatus) {
        val accepted = outcome as? ExecutionValidationMemoryStatus.Accepted
        builder[TaskInstancesTable.status] = if (accepted != null) TaskStatus.SUCCESS.name else TaskStatus.FAILED.name
        builder[TaskInstancesTable.validationStrategy] = outcome.validationStrategy.name
        builder[TaskInstancesTable.failToPassTestSuitesJson] = accepted?.tests?.failToPass
        builder[TaskInstancesTable.passToPassTestSuitesJson] = accepted?.tests?.passToPass
        builder[TaskInstancesTable.dockerFileContent] = accepted?.environment?.dockerFileContent
        builder[TaskInstancesTable.imageUrl] = accepted?.environment?.imageUrl
        builder[TaskInstancesTable.postCloneScript] = accepted?.environment?.postCloneScript?.content
        builder[TaskInstancesTable.postCloneScriptName] = accepted?.environment?.postCloneScript?.name
        if (accepted == null) builder[TaskInstancesTable.executionValidationReport] = null
    }

    /**
     * Saves [item]'s results on the task a worker claimed from [batchId] and puts it back in the queue, for the stage its
     * results lead to, with a fresh attempt count. One write, so a task is never waiting for the next stage without the
     * results that stage reads. Returns false, writing nothing, when the task is no longer RUNNING in [batchId].
     */
    suspend fun saveStageResults(collectionId: String, batchId: String, item: TaskInstance, scope: OwnerScope): Boolean = dbQuery {
        val now = Clock.System.now()
        TaskInstancesTable.update({
            taskInCollection(collectionId, item.instanceId) and collectionWithin(scope) and claimedIn(batchId)
        }) {
            applyCodeChange(it, item)
            applyMutableFields(it, item, now)
            it[status] = TaskStatus.PENDING.name
            it[attempt] = 0
        } == 1
    }

    private fun resolveCommitAndPullRequest(item: TaskInstance): Pair<String?, String?> {
        val isCommit = item.isCommit ?: false
        return if (isCommit) {
            val commitId = insertCommitIfAbsent(item.repo, item.baseCommit)
            Pair(commitId, null)
        } else {
            val pullRequestId = insertPullRequestIfAbsent(item.repo, item.changeId)
            Pair(null, pullRequestId)
        }
    }

    private fun ResultRow.toTaskInstance(): TaskInstance {
        val instanceId = this[TaskInstancesTable.taskInstanceId]
        return TaskInstance(
            instanceId = instanceId,
            changeId = this[TaskInstancesTable.changeId],
            repo = this[TaskInstancesTable.repo],
            baseCommit = getOrNull(CommitsTable.sha) ?: this[TaskInstancesTable.baseCommitId],
            patch = this[TaskInstancesTable.codePatch],
            testPatch = this[TaskInstancesTable.testPatch],
            problemStatement = this[TaskInstancesTable.problemStatement] ?: "",
            hintsText = this[TaskInstancesTable.hintsText],
            tags = this[TaskInstancesTable.tags],
            createdAt = this[TaskInstancesTable.codeChangeCreatedAt],
            issueNumbers = this[TaskInstancesTable.issueNumbers],
            failToPass = this[TaskInstancesTable.failToPassTestSuitesJson],
            passToPass = this[TaskInstancesTable.passToPassTestSuitesJson],
            dockerFileContent = this[TaskInstancesTable.dockerFileContent],
            imageUrl = this[TaskInstancesTable.imageUrl],
            postCloneScript = this[TaskInstancesTable.postCloneScript],
            postCloneScriptName = this[TaskInstancesTable.postCloneScriptName],
            url = this[TaskInstancesTable.repoUrl],
            httpUrl = getOrNull(RepositoriesTable.httpUrl),
            sshUrl = getOrNull(RepositoriesTable.sshUrl),
            isCommit = this[TaskInstancesTable.isCommit],
            version = this[TaskInstancesTable.version],
            status = TaskStatus.valueOf(this[TaskInstancesTable.status]),
            attempt = this[TaskInstancesTable.attempt],
            validationStrategy = this[TaskInstancesTable.validationStrategy]?.let(ValidationStrategy::valueOf),
            executionValidationReport = this[TaskInstancesTable.executionValidationReport],
        )
    }

    companion object {
        private const val CLAIM_LOOP_WARN_THRESHOLD = 100
    }
}

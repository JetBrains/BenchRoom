package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.exists
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.notExists
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.BuildEntity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.toBuild
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.toEntity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.runWithin
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import kotlin.time.Clock
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.BuildsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.TaskInstancesTable

class BuildRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {

    suspend fun create(build: Build) = dbQuery {
        val entity = build.toEntity()
        BuildsTable.insert {
            it[id] = entity.id
            it[buildConfigId] = entity.buildConfigId
            it[pipelineRunId] = entity.pipelineRunId
            it[validationBatchId] = entity.validationBatchId
            it[status] = entity.status
            it[createdAt] = entity.createdAt
            it[updatedAt] = entity.updatedAt
            it[errorMessage] = entity.errorMessage
        }
    }

    /**
     * Inserts multiple builds in a single transaction.
     */
    suspend fun createAll(builds: List<Build>) {
        if (builds.isEmpty()) return
        dbQuery {
            BuildsTable.batchInsert(builds.map { it.toEntity() }) { build ->
                this[BuildsTable.id] = build.id
                this[BuildsTable.buildConfigId] = build.buildConfigId
                this[BuildsTable.pipelineRunId] = build.pipelineRunId
                this[BuildsTable.validationBatchId] = build.validationBatchId
                this[BuildsTable.status] = build.status
                this[BuildsTable.createdAt] = build.createdAt
                this[BuildsTable.updatedAt] = build.updatedAt
                this[BuildsTable.errorMessage] = build.errorMessage
            }
        }
    }

    /**
     * Moves the build to [status] unless it already ended: webhooks, the TeamCity poll and a stop from
     * the UI all report the same build, in no guaranteed order, and the first terminal state wins.
     */
    suspend fun transitionStatus(
        buildId: String,
        status: BuildState,
        error: String?,
        scope: OwnerScope,
    ): BuildTransition = dbQuery {
        val current = BuildsTable.selectAll().where { visibleBuild(buildId, scope) }.singleOrNull()
            ?.let { BuildState.valueOf(it[BuildsTable.status]) }
            ?: return@dbQuery BuildTransition.NotFound
        if (current.isTerminal || current == status) return@dbQuery BuildTransition.Unchanged(current)
        BuildsTable.update({ (BuildsTable.id eq buildId) and (BuildsTable.status eq current.name) }) {
            it[BuildsTable.status] = status.name
            it[updatedAt] = Clock.System.now()
            it[errorMessage] = error
        }
        BuildTransition.Applied(previous = current)
    }

    suspend fun findById(buildId: String, scope: OwnerScope): Build? = dbQuery {
        BuildsTable.selectAll().where { visibleBuild(buildId, scope) }.singleOrNull()?.toBuild()
    }

    suspend fun findByPipelineRunId(runId: String, scope: OwnerScope): List<Build> =
        findByPipelineRunIds(listOf(runId), scope)

    suspend fun findByPipelineRunIds(runIds: List<String>, scope: OwnerScope): List<Build> {
        if (runIds.isEmpty()) return emptyList()
        return dbQuery {
            BuildsTable.selectAll()
                .where { (BuildsTable.pipelineRunId inList runIds) and runWithin(BuildsTable.pipelineRunId, scope) }
                .orderBy(BuildsTable.createdAt, SortOrder.ASC)
                .map { it.toBuild() }
        }
    }

    /**
     * The newest build of each batch of [runIds], where that build ended without finishing
     * (see [Build.endedUnfinished]) and its batch still has PENDING tasks. A search build
     * has no batch and qualifies on its state alone.
     */
    suspend fun findResumable(runIds: List<String>, scope: OwnerScope): List<Build> {
        if (runIds.isEmpty()) return emptyList()
        return dbQuery {
            BuildsTable.selectAll()
                .where {
                    (BuildsTable.pipelineRunId inList runIds) and
                        runWithin(BuildsTable.pipelineRunId, scope) and
                        notExists(newerAttemptOfSameBatch()) and
                        buildEndedUnfinished() and
                        (BuildsTable.validationBatchId.isNull() or exists(pendingTasksOfBatch()))
                }
                .orderBy(BuildsTable.createdAt, SortOrder.ASC)
                .map { it.toBuild() }
        }
    }

    private fun visibleBuild(buildId: String, scope: OwnerScope): Op<Boolean> =
        (BuildsTable.id eq buildId) and runWithin(BuildsTable.pipelineRunId, scope)

    private fun pendingTasksOfBatch(): Query =
        TaskInstancesTable.select(TaskInstancesTable.id).where {
            (TaskInstancesTable.batchId eq BuildsTable.validationBatchId) and
                (TaskInstancesTable.status eq TaskStatus.PENDING.name)
        }

    private fun ResultRow.toBuild() = toBuildEntity().toBuild()

    private fun ResultRow.toBuildEntity() = BuildEntity(
        id = this[BuildsTable.id],
        buildConfigId = this[BuildsTable.buildConfigId],
        pipelineRunId = this[BuildsTable.pipelineRunId],
        validationBatchId = this[BuildsTable.validationBatchId],
        status = this[BuildsTable.status],
        createdAt = this[BuildsTable.createdAt],
        updatedAt = this[BuildsTable.updatedAt],
        errorMessage = this[BuildsTable.errorMessage],
    )
}

sealed interface BuildTransition {
    data object NotFound : BuildTransition
    data class Unchanged(val current: BuildState) : BuildTransition
    data class Applied(val previous: BuildState) : BuildTransition
}

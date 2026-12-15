package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.alias
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.common.model.domain.*
import java.util.UUID
import kotlin.time.Clock
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.PipelineRunEntity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.runOwnedWithin
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.CollectionsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ConfigsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.PipelineRunsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.UsersTable

class PipelineRunRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {
    /**
     * Creates a new pipeline run, generating its own ID and timestamps.
     * Returns the generated run ID.
     */
    suspend fun createNewRun(
        params: PipelineRunParameters,
        collectionId: String,
        configId: String,
        runType: RunType,
        ownerId: String,
    ): String {
        val id = UUID.randomUUID().toString()
        val now = Clock.System.now()
        dbQuery {
            PipelineRunsTable.insert {
                it[PipelineRunsTable.id] = id
                it[PipelineRunsTable.ownerId] = ownerId
                it[PipelineRunsTable.runType] = runType.name
                it[maxTasksToFind] = params.searchParameters?.maxTasksToFind
                it[maxTasksToValidate] = params.validationParameters?.maxTasksToValidate
                it[maxParallelTeamCityBuilds] = params.validationParameters?.maxParallelTeamCityBuilds
                it[PipelineRunsTable.collectionId] = collectionId
                it[PipelineRunsTable.configId] = configId

                it[specificCommitHashes] = params.specificCommitHashes.ifEmpty { null }
                it[specificPrNumbers] = params.specificPrNumbers.ifEmpty { null }
                it[specificRepoIdentifiers] = params.specificRepoIdentifiers.ifEmpty { null }
                it[reuseExistingTasks] = params.reuseExistingTasks
                it[tracksFoundTasks] = runType == RunType.SEARCH

                it[createdAt] = now
                it[updatedAt] = now
            }
        }
        return id
    }

    /**
     * Removes a run that never got a build. Only valid before anything references it: builds,
     * batches and tasks all point at a run, so the caller must have removed those first.
     */
    suspend fun delete(runId: String, scope: OwnerScope) = dbQuery {
        PipelineRunsTable.deleteWhere { (PipelineRunsTable.id eq runId) and runOwnedWithin(scope) }
    }

    suspend fun findById(runId: String, scope: OwnerScope): PipelineRunEntity? = dbQuery {
        fullJoin()
            .where { (PipelineRunsTable.id eq runId) and runOwnedWithin(scope) }
            .map { it.toPipelineRunEntity() }
            .singleOrNull()
    }

    suspend fun listRecent(scope: OwnerScope, limit: Int = 20): List<PipelineRunEntity> = dbQuery {
        fullJoin()
            .where { runOwnedWithin(scope) }
            .orderBy(PipelineRunsTable.createdAt, SortOrder.DESC)
            .limit(limit)
            .map { it.toPipelineRunEntity() }
    }

    suspend fun listByTag(tagId: String, scope: OwnerScope): List<PipelineRunEntity> = dbQuery {
        fullJoin()
            .where { (CollectionsTable.tag eq tagId) and runOwnedWithin(scope) }
            .orderBy(PipelineRunsTable.createdAt, SortOrder.DESC)
            .map { it.toPipelineRunEntity() }
    }

    suspend fun listByCollectionId(collectionId: String, scope: OwnerScope): List<PipelineRunEntity> = dbQuery {
        fullJoin()
            .where { (PipelineRunsTable.collectionId eq collectionId) and runOwnedWithin(scope) }
            .orderBy(PipelineRunsTable.createdAt, SortOrder.DESC)
            .map { it.toPipelineRunEntity() }
    }

    // The dataset's creator, which is not necessarily who started the run (validating a shared
    // dataset, for one) — hence the second, aliased join onto users.
    private val collectionOwner = UsersTable.alias("collection_owner")

    private fun fullJoin() =
        PipelineRunsTable
            .innerJoin(CollectionsTable)
            .join(ConfigsTable, JoinType.INNER, PipelineRunsTable.configId, ConfigsTable.id)
            // Explicit condition: configs and collections carry owner FKs to users too, so an
            // implicit join would be ambiguous. The run's owner is who started it.
            .join(UsersTable, JoinType.INNER, PipelineRunsTable.ownerId, UsersTable.id)
            .join(collectionOwner, JoinType.INNER, CollectionsTable.ownerId, collectionOwner[UsersTable.id])
            .selectAll()

    private fun ResultRow.toPipelineRunEntity() = PipelineRunEntity(
        id = this[PipelineRunsTable.id],
        collection = Collection(
            id = this[CollectionsTable.id],
            tag = this[CollectionsTable.tag],
            ownerEmail = this[collectionOwner[UsersTable.email]],
            createdAt = this[CollectionsTable.createdAt],
            updatedAt = this[CollectionsTable.updatedAt],
        ),
        parameters = PipelineRunParameters(
            presetName = this[ConfigsTable.name],
            searchParameters = this[PipelineRunsTable.maxTasksToFind]?.let { SearchParameters(it) },
            validationParameters = ValidationParameters(
                maxTasksToValidate = this[PipelineRunsTable.maxTasksToValidate],
                maxParallelTeamCityBuilds = this[PipelineRunsTable.maxParallelTeamCityBuilds],
            ),
            specificCommitHashes = this[PipelineRunsTable.specificCommitHashes] ?: emptyList(),
            specificPrNumbers = this[PipelineRunsTable.specificPrNumbers] ?: emptyList(),
            specificRepoIdentifiers = this[PipelineRunsTable.specificRepoIdentifiers] ?: emptyList(),
            reuseExistingTasks = this[PipelineRunsTable.reuseExistingTasks],
        ),
        ownerEmail = this[UsersTable.email],
        tracksFoundTasks = this[PipelineRunsTable.tracksFoundTasks],
        createdAt = this[PipelineRunsTable.createdAt],
        updatedAt = this[PipelineRunsTable.updatedAt],
    )
}

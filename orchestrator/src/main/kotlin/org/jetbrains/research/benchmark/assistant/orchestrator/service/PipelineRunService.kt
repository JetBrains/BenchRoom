package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.BuildAttempt
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.PipelineRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.PipelineRunEntity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.toPipelineRun
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstanceSummary
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.ValidationJob
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.TaskInstanceStats
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.ValidationJobStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.BuildRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityUrls

/**
 * Mostly CRUD operations related to pipeline runs.
 *
 * Every read is restricted to the caller's [OwnerScope], resolved once per request at the API edge.
 *
 * [teamCityBaseUrl] is the TeamCity server URL used to build "open in TeamCity" links for a run's
 * builds; null when TeamCity is disabled, in which case jobs carry no link.
 */
class PipelineRunService(
    private val runRepo: PipelineRunRepository,
    private val buildRepo: BuildRepository,
    private val taskRepo: TaskInstanceRepository,
    private val teamCityBaseUrl: String? = null,
) {
    suspend fun getRun(runId: String, scope: OwnerScope): PipelineRun? =
        runRepo.findById(runId, scope)?.let { listOf(it).mapToPipelineRuns(scope).single() }

    suspend fun listRecentRuns(scope: OwnerScope, limit: Int = 20): List<PipelineRun> =
        runRepo.listRecent(scope, limit).mapToPipelineRuns(scope)

    suspend fun listRunsByTag(tagId: String, scope: OwnerScope): List<PipelineRun> =
        runRepo.listByTag(tagId, scope).mapToPipelineRuns(scope)

    private suspend fun List<PipelineRunEntity>.mapToPipelineRuns(scope: OwnerScope): List<PipelineRun> {
        val buildsByRun = buildRepo.findByPipelineRunIds(map { it.id }, scope).groupBy { it.pipelineRunId }
        return map { run -> run.toPipelineRun(RunStatus.of(buildsByRun[run.id].orEmpty().map { it.toAttempt() })) }
    }

    private fun Build.toAttempt(): BuildAttempt {
        val effective = if (status == BuildState.FINISHED && errorMessage != null) BuildState.FAILED else status
        return BuildAttempt(batchId = validationBatchId, state = effective, createdAt = createdAt)
    }

    suspend fun getValidationJobs(runId: String, scope: OwnerScope): List<ValidationJob> =
        buildRepo.findByPipelineRunId(runId, scope).map { it.toValidationJob() }

    private fun Build.toValidationJob(): ValidationJob {
        val jobStatus = when (status) {
            BuildState.QUEUED -> ValidationJobStatus.QUEUED
            BuildState.RUNNING -> ValidationJobStatus.RUNNING
            BuildState.FINISHED -> if (errorMessage == null) ValidationJobStatus.SUCCESS else ValidationJobStatus.FAILED
            BuildState.FAILED -> ValidationJobStatus.FAILED
            BuildState.UNKNOWN -> ValidationJobStatus.UNKNOWN
            BuildState.CANCELED -> ValidationJobStatus.CANCELLED
        }
        return ValidationJob(
            id = id,
            pipelineRunId = pipelineRunId,
            taskInstanceId = validationBatchId,
            status = jobStatus,
            createdAt = createdAt,
            updatedAt = updatedAt,
            errorMessage = errorMessage,
            webUrl = teamCityBaseUrl?.let { TeamCityUrls.buildUrl(it, id) },
        )
    }

    // A task belongs to whoever owns its collection; reads are scoped like everything else
    // (service accounts and admins see all).

    suspend fun getTaskInstance(taskInstanceId: String, scope: OwnerScope): TaskInstance? =
        taskRepo.findByTaskInstanceId(taskInstanceId, scope)

    suspend fun getTaskInstancesByBatchId(
        batchId: String,
        scope: OwnerScope,
        status: TaskStatus? = null,
        page: Page,
    ): List<TaskInstance> = taskRepo.findByBatchId(batchId, scope, status, page)

    suspend fun getTaskInstancesByCollectionId(
        collectionId: String,
        scope: OwnerScope,
        status: TaskStatus? = null,
        page: Page,
    ): List<TaskInstance> = taskRepo.findByCollectionId(collectionId, scope, status, page)

    suspend fun getTaskInstancesByCollectionIdAfter(
        collectionId: String, scope: OwnerScope, status: TaskStatus?, after: String?, limit: Int,
    ): List<TaskInstance> = taskRepo.findByCollectionIdAfter(collectionId, scope, status, after, limit)

    suspend fun getTaskSummariesByBatchId(
        batchId: String, scope: OwnerScope, status: TaskStatus?, page: Page,
    ): List<TaskInstanceSummary> = taskRepo.summariesByBatchId(batchId, scope, status, page)

    suspend fun getTaskSummariesByCollectionId(
        collectionId: String, scope: OwnerScope, status: TaskStatus?, page: Page,
    ): List<TaskInstanceSummary> = taskRepo.summariesByCollectionId(collectionId, scope, status, page)

    suspend fun getValidationCandidateSummaries(collectionId: String, scope: OwnerScope, page: Page): List<TaskInstanceSummary> =
        taskRepo.validationCandidateSummaries(collectionId, scope, page)

    suspend fun getTaskSummariesBySearchRunId(
        searchRunId: String, scope: OwnerScope, status: TaskStatus?, page: Page,
    ): List<TaskInstanceSummary> = taskRepo.summariesBySearchRunId(searchRunId, scope, status, page)

    suspend fun countTaskInstancesByBatchId(batchId: String, scope: OwnerScope, status: TaskStatus? = null): Long =
        taskRepo.countByBatchId(batchId, scope, status)

    suspend fun countTaskInstancesByCollectionId(collectionId: String, scope: OwnerScope, status: TaskStatus? = null): Long =
        taskRepo.countByCollectionId(collectionId, scope, status)

    suspend fun countValidationCandidates(collectionId: String, scope: OwnerScope): Long =
        taskRepo.countValidationCandidates(collectionId, scope)

    suspend fun taskRepositoriesByCollectionId(collectionId: String, scope: OwnerScope, status: TaskStatus? = null): List<String> =
        taskRepo.repositoriesByCollectionId(collectionId, scope, status)

    suspend fun countTaskInstancesBySearchRunId(searchRunId: String, scope: OwnerScope, status: TaskStatus? = null): Long =
        taskRepo.countBySearchRunId(searchRunId, scope, status)

    suspend fun taskInstanceStatsByBatchId(batchId: String, scope: OwnerScope): TaskInstanceStats =
        taskRepo.statsByBatchId(batchId, scope)

    suspend fun taskInstanceStatsByCollectionId(collectionId: String, scope: OwnerScope): TaskInstanceStats =
        taskRepo.statsByCollectionId(collectionId, scope)

    suspend fun taskInstanceStatsBySearchRunId(searchRunId: String, scope: OwnerScope): TaskInstanceStats =
        taskRepo.statsBySearchRunId(searchRunId, scope)
}

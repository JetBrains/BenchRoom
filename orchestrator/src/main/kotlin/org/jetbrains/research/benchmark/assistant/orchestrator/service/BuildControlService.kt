package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.BuildType
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.PipelineRunEntity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.BuildRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.BuildTransition
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityWebhookEvent
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException

/**
 * Keeps BenchRoom's view of its TeamCity builds current and lets users act on them: stop and
 * restart one build, or pause and resume a whole run or dataset.
 *
 * "Resume" restarts each batch that still has PENDING tasks, so it continues exactly the tasks the
 * paused builds had, with the run's original split — not whatever else is pending in the dataset.
 * A new run of the dataset may take those tasks first, leaving the resume less, or nothing, to restart.
 */
class BuildControlService(
    private val buildRepo: BuildRepository,
    private val runRepo: PipelineRunRepository,
    private val collectionRepo: CollectionRepository,
    private val taskRepo: TaskInstanceRepository,
    private val teamCityClient: TeamCityClient,
    private val orchestratorService: OrchestratorService,
    private val buildStateTracker: BuildStateTracker,
) {
    private val logger = LoggerFactory.getLogger(BuildControlService::class.java)

    /**
     * An unknown id is ignored rather than rejected: it is a build this environment did not trigger,
     * e.g. one started by hand in the TeamCity UI.
     */
    suspend fun handleWebhook(event: TeamCityWebhookEvent, scope: OwnerScope): WebhookOutcome {
        val buildId = event.payload?.id?.toString() ?: return WebhookOutcome.IGNORED
        val update = event.toBuildUpdate() ?: return WebhookOutcome.IGNORED
        return when (buildStateTracker.modifyBuildState(buildId, update.state, update.message, scope)) {
            BuildTransition.NotFound -> WebhookOutcome.UNKNOWN_BUILD
            else -> WebhookOutcome.APPLIED
        }
    }

    suspend fun stopBuild(buildId: String, scope: OwnerScope, stoppedBy: String): ServiceResult<Unit> {
        val build = buildRepo.findById(buildId, scope)
            ?: return ServiceResult.Error("Build '$buildId' not found", ErrorKind.NotFound)
        if (build.status.isTerminal) return ServiceResult.Error("Build '$buildId' has already ended", ErrorKind.Conflict)
        return cancel(build, stoppedBy, scope)
    }

    /** Stops every build of the run that has not ended yet; succeeds with how many it stopped. */
    suspend fun stopRun(runId: String, scope: OwnerScope, stoppedBy: String): ServiceResult<Int> {
        runRepo.findById(runId, scope) ?: return ServiceResult.Error("Run '$runId' not found", ErrorKind.NotFound)
        return stopAll(buildRepo.findByPipelineRunId(runId, scope), stoppedBy, scope)
    }

    suspend fun pauseCollection(collectionId: String, scope: OwnerScope, stoppedBy: String): ServiceResult<Int> {
        val runs = runsOfCollection(collectionId, scope) ?: return collectionNotFound(collectionId)
        return stopAll(buildRepo.findByPipelineRunIds(runs.map { it.id }, scope), stoppedBy, scope)
    }

    /** Starts a new build for the same run and batch as [buildId], which must have stopped or failed. */
    suspend fun restartBuild(
        buildId: String,
        scope: OwnerScope,
        envParameters: RunEnvParameters?,
    ): ServiceResult<Build> {
        val build = buildRepo.findById(buildId, scope)
            ?: return ServiceResult.Error("Build '$buildId' not found", ErrorKind.NotFound)
        if (!build.status.isTerminal) return ServiceResult.Error("Build '$buildId' is still going; stop it first", ErrorKind.Conflict)
        if (!build.endedUnfinished) {
            return ServiceResult.Error(
                "Build '$buildId' did not stop or fail, so it left nothing to restart; use Re-run to start a new run",
                ErrorKind.Conflict,
            )
        }
        val newest = buildRepo.findByPipelineRunId(build.pipelineRunId, scope)
            .filter { it.validationBatchId == build.validationBatchId }
            .maxBy { it.createdAt }
        if (newest.id != build.id) {
            return ServiceResult.Error("Build '$buildId' was already restarted as build '${newest.id}'", ErrorKind.Conflict)
        }
        val env = when (val resolved = orchestratorService.resolveEnvParametersForRun(build.pipelineRunId, scope, build.type, envParameters)) {
            is ServiceResult.Success -> resolved.value
            is ServiceResult.Error -> return resolved
        }
        return relaunch(build, env, scope)
    }

    /** Restarts every batch of the run whose newest build ended with PENDING tasks left. */
    suspend fun resumeRun(
        runId: String,
        user: CallerIdentity.User,
        scope: OwnerScope,
        envParameters: RunEnvParameters?,
    ): ServiceResult<List<Build>> {
        val run = runRepo.findById(runId, scope) ?: return ServiceResult.Error("Run '$runId' not found", ErrorKind.NotFound)
        return resume(listOf(run), user, scope, envParameters)
    }

    suspend fun resumeCollection(
        collectionId: String,
        user: CallerIdentity.User,
        scope: OwnerScope,
        envParameters: RunEnvParameters?,
    ): ServiceResult<List<Build>> {
        val runs = runsOfCollection(collectionId, scope) ?: return collectionNotFound(collectionId)
        return resume(runs, user, scope, envParameters)
    }

    private suspend fun resume(
        runs: List<PipelineRunEntity>,
        user: CallerIdentity.User,
        scope: OwnerScope,
        envParameters: RunEnvParameters?,
    ): ServiceResult<List<Build>> {
        val resumable = buildRepo.findResumable(runs.map { it.id }, scope)
        if (resumable.isEmpty()) {
            return ServiceResult.Error("Nothing to resume: no stopped or failed build has tasks left to validate", ErrorKind.Conflict)
        }
        logger.info("${user.email} resumes ${resumable.size} builds")
        val launched = mutableListOf<Build>()
        val failures = mutableListOf<ServiceResult.Error>()
        for (build in resumable) {
            when (val restarted = restartBuild(build.id, scope, envParameters)) {
                is ServiceResult.Success -> launched += restarted.value
                is ServiceResult.Error -> failures += restarted
            }
        }
        if (launched.isEmpty()) return combine(failures)
        return ServiceResult.Success(launched)
    }

    private suspend fun relaunch(build: Build, env: RunEnvParameters, scope: OwnerScope): ServiceResult<Build> {
        val batchId = build.validationBatchId
        if (batchId != null && taskRepo.findPendingIdsInBatch(batchId, scope).isEmpty()) {
            return ServiceResult.Error("Batch '$batchId' has no PENDING tasks left to validate", ErrorKind.Conflict)
        }
        val tcBuildId = runCatching {
            when (build.type) {
                BuildType.SEARCH -> teamCityClient.triggerSearchBuild(build.pipelineRunId, env)
                BuildType.VALIDATION -> teamCityClient.triggerValidationBuild(
                    build.pipelineRunId,
                    checkNotNull(batchId),
                    env,
                    orchestratorService.agentProfileOfRun(build.pipelineRunId, scope),
                )
            }
        }.onFailure { if (it is CancellationException) throw it }
            .getOrElse { return ServiceResult.Error("Failed to trigger TeamCity build: ${it.message}", ErrorKind.ExternalFailure) }

        val restarted = Build.restartOf(build, tcBuildId)
        buildRepo.create(restarted)
        if (batchId != null) taskRepo.assignBuildToPendingTasksOfBatch(batchId, tcBuildId, scope)
        logger.info("[run=${build.pipelineRunId}] Restarted build ${build.id} as $tcBuildId")
        return ServiceResult.Success(restarted)
    }

    private suspend fun stopAll(builds: List<Build>, stoppedBy: String, scope: OwnerScope): ServiceResult<Int> {
        val active = builds.filterNot { it.status.isTerminal }
        if (active.isEmpty()) return ServiceResult.Error("Nothing to stop: no build is queued or running", ErrorKind.Conflict)
        val failures = active.mapNotNull { cancel(it, stoppedBy, scope) as? ServiceResult.Error }
        if (failures.size == active.size) return combine(failures)
        return ServiceResult.Success(active.size - failures.size)
    }

    /**
     * Records the stop right away instead of waiting for a webhook, which arrives only after
     * TeamCity has killed the agent.
     */
    private suspend fun cancel(build: Build, stoppedBy: String, scope: OwnerScope): ServiceResult<Unit> {
        val message = "Stopped from BenchRoom by $stoppedBy"
        runCatching { teamCityClient.cancelBuild(build.id, message) }
            .onFailure { if (it is CancellationException) throw it }
            .onFailure { e ->
                // It may have ended on its own in the meantime; record that rather than failing.
                val ended = runCatching { teamCityClient.fetchBuild(build.id)?.toBuildUpdate() }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                if (ended != null && ended.state.isTerminal) {
                    buildStateTracker.modifyBuildState(build.id, ended.state, ended.message, scope)
                    return ServiceResult.Success(Unit)
                }
                return ServiceResult.Error("Failed to stop TeamCity build ${build.id}: ${e.message}", ErrorKind.ExternalFailure)
            }
        buildStateTracker.modifyBuildState(build.id, BuildState.CANCELED, message, scope)
        return ServiceResult.Success(Unit)
    }

    private suspend fun runsOfCollection(collectionId: String, scope: OwnerScope): List<PipelineRunEntity>? {
        val collection = collectionRepo.findById(collectionId, scope) ?: return null
        return runRepo.listByCollectionId(collection.id, scope)
    }

    private fun collectionNotFound(collectionId: String) =
        ServiceResult.Error("Collection with id '$collectionId' not found", ErrorKind.NotFound)

    // Takes the first failure's kind: the builds of one request usually fail for the same reason.
    private fun combine(failures: List<ServiceResult.Error>) =
        ServiceResult.Error(failures.map { it.message }.distinct().joinToString("; "), failures.first().kind)

    enum class WebhookOutcome { APPLIED, UNKNOWN_BUILD, IGNORED }
}

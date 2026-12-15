package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueSystemId
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jetbrains.research.benchmark.assistant.common.model.domain.*
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AgentProfile
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MainConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.inertFilters
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.problems
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationConfigSections
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.VcsId
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.Preset
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.BuildType
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.RunPresetSections
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.SearchPresetSections
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.ValidationPresetSections
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.PresetSections
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.CollectionTarget
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException

/**
 * Core pipeline run triggering logic.
 *
 * Ownership is enforced by the [OwnerScope] each method receives, resolved once per request at the
 * API edge; the methods that create something owned also take the [CallerIdentity.User] who will
 * own it. What does not belong to anyone — the execution-validation memory — takes neither.
 *
 * A search never collects again what the collection already holds, and a task leaves a collection only
 * through [removeTaskInstance]. Whether a validation takes over earlier acceptances (`reuseExistingTasks`)
 * is decided in [startValidation].
 */
class OrchestratorService(
    private val runRepo: PipelineRunRepository,
    private val batchRepo: ValidationBatchRepository,
    private val buildRepo: BuildRepository,
    private val collectionRepo: CollectionRepository,
    private val configRepo: ConfigRepository,
    private val taskInstanceRepo: TaskInstanceRepository,
    private val executionValidationMemoryRepo: ExecutionValidationMemoryRepository,
    private val teamCityClient: TeamCityClient,
    private val defaultEnvParameters: RunEnvParameters = RunEnvParameters(SecretToken(""), SecretToken("")),
    private val smokeModeEnabled: Boolean = false,
    private val buildStateTracker: BuildStateTracker = BuildStateTracker(buildRepo, taskInstanceRepo),
    private val tokenVerifier: RunTokenVerifier = RunTokenVerifier.ACCEPT_ALL,
) {
    private val logger = LoggerFactory.getLogger(OrchestratorService::class.java)

    suspend fun updateBuildState(
        buildId: String,
        status: BuildState,
        errorMessage: String?,
        scope: OwnerScope,
    ): Boolean = buildStateTracker.modifyBuildState(buildId, status, errorMessage, scope) != BuildTransition.NotFound

    /**
     * The credentials a new build of an existing run goes out with: [provided] where it has them,
     * the environment's defaults otherwise, and the tokens the run's own config needs are mandatory
     * (see [resolveRunEnvParameters]).
     */
    suspend fun resolveEnvParametersForRun(
        runId: String,
        scope: OwnerScope,
        buildType: BuildType,
        provided: RunEnvParameters?,
    ): ServiceResult<RunEnvParameters> {
        val main = configRepo.findMainConfigByPipelineRunId(runId, scope)
            ?: return ServiceResult.Error("Run '$runId' not found", ErrorKind.NotFound)
        return resolveRunEnvParameters(provided, main, buildType)
    }

    /** The agents a new validation build of an existing run goes to: those of the run's own config. */
    suspend fun agentProfileOfRun(runId: String, scope: OwnerScope): AgentProfile =
        configRepo.findAgentProfileByPipelineRunId(runId, scope) ?: AgentProfile.STANDARD

    /**
     * Adds the uploaded tasks to the collection. A task it already holds is kept as it is. Uploading what is
     * already there succeeds, so a retried upload does too.
     */
    suspend fun uploadTaskInstances(
        collectionId: String,
        items: List<TaskInstance>,
        scope: OwnerScope,
        searchRunId: String? = null,
    ): ServiceResult<Int> {
        val collection = collectionRepo.findById(collectionId, scope)
            ?: return ServiceResult.Error("Collection with id '$collectionId' not found", ErrorKind.NotFound)
        val creditedRunId = when (val credited = creditedSearchRun(searchRunId, collection.id, scope)) {
            is ServiceResult.Success -> credited.value
            is ServiceResult.Error -> return credited
        }
        return ServiceResult.Success(taskInstanceRepo.saveAll(collection.id, items, creditedRunId))
    }

    /**
     * The run the uploaded tasks are recorded as found by. A run with `tracksFoundTasks` false is never credited,
     * so it never lists a partial set; its tasks are still saved, so a restarted build of an old search run keeps
     * uploading.
     */
    private suspend fun creditedSearchRun(searchRunId: String?, collectionId: String, scope: OwnerScope): ServiceResult<String?> {
        if (searchRunId == null) return ServiceResult.Success(null)
        val run = runRepo.findById(searchRunId, scope)
            ?: return ServiceResult.Error("Search run '$searchRunId' not found", ErrorKind.NotFound)
        if (run.collection.id != collectionId) {
            return ServiceResult.Error(
                "Search run '$searchRunId' writes to collection '${run.collection.id}', not '$collectionId'",
                ErrorKind.Invalid,
            )
        }
        return ServiceResult.Success(run.id.takeIf { run.tracksFoundTasks })
    }

    suspend fun isTaskInCollection(collectionId: String, taskInstanceId: String, scope: OwnerScope): Boolean =
        taskInstanceRepo.existsInCollection(collectionId, taskInstanceId, scope)

    suspend fun updateTaskInstances(collectionId: String, items: List<TaskInstance>, scope: OwnerScope): ServiceResult<Int> {
        val updated = taskInstanceRepo.updateAll(collectionId, items, scope)
        if (updated == 0) return ServiceResult.Error("No matching task instances found to update", ErrorKind.NotFound)
        return ServiceResult.Success(updated)
    }

    /**
     * Saves what a validation stage found for the task a worker claimed from [batchId], which then waits for the next
     * stage; refused once the task is no longer RUNNING in that batch.
     */
    suspend fun saveStageResults(collectionId: String, batchId: String, item: TaskInstance, scope: OwnerScope): ServiceResult<Unit> {
        if (!taskInstanceRepo.saveStageResults(collectionId, batchId, item, scope)) {
            return noLongerClaimed(item.instanceId, collectionId)
        }
        return ServiceResult.Success(Unit)
    }

    /** Moves the task a worker claimed from [batchId]; refused once the task is no longer RUNNING in that batch. */
    suspend fun updateTaskInstanceStatus(
        collectionId: String,
        taskInstanceId: String,
        batchId: String,
        newStatus: TaskStatus,
        scope: OwnerScope,
        newAttemptNumber: Int? = null,
    ): ServiceResult<Unit> {
        if (!taskInstanceRepo.updateClaimedStatus(collectionId, taskInstanceId, batchId, newStatus, scope, newAttemptNumber)) {
            return noLongerClaimed(taskInstanceId, collectionId)
        }
        return ServiceResult.Success(Unit)
    }

    /**
     * Completes the task in the collection with what validating it produced: SUCCESS with its
     * results, or FAILED with none, either way replacing whatever the task held before. An acceptance
     * is also kept apart from the collection, for runs that reuse existing tasks; a rejection never
     * removes an earlier one. [validatedTask] is the task's content as it was validated.
     */
    suspend fun recordValidationOutcome(
        collectionId: String,
        batchId: String,
        outcome: ExecutionValidationMemoryStatus,
        validatedTask: TaskInstance?,
        scope: OwnerScope,
    ): ServiceResult<Unit> {
        if (!taskInstanceRepo.recordClaimedOutcome(collectionId, batchId, outcome, scope, validatedTask)) {
            return noLongerClaimed(outcome.taskInstanceId, collectionId)
        }
        return ServiceResult.Success(Unit)
    }

    private fun noLongerClaimed(taskInstanceId: String, collectionId: String) = ServiceResult.Error(
        "Task instance '$taskInstanceId' is no longer claimed in collection '$collectionId': it was removed, or it is no longer RUNNING",
        ErrorKind.NotFound,
    )

    /**
     * Removes the task from the collection, whatever its status. Owner only: the scope is the caller's
     * own collections, admins included.
     */
    suspend fun removeTaskInstance(
        collectionId: String,
        taskInstanceId: String,
        owner: CallerIdentity.User,
    ): ServiceResult<Unit> {
        val collection = collectionRepo.findById(collectionId, OwnerScope.Owners(listOf(owner.id)))
            ?: return ServiceResult.Error("Collection '$collectionId' not found", ErrorKind.NotFound)
        if (!taskInstanceRepo.deleteTaskInstance(collection.id, taskInstanceId)) {
            return ServiceResult.Error("Task instance '$taskInstanceId' is not in collection '$collectionId'", ErrorKind.NotFound)
        }
        return ServiceResult.Success(Unit)
    }

    suspend fun updateCollectionTag(collectionId: String, newTag: String, scope: OwnerScope): ServiceResult<Boolean> {
        if (newTag.isBlank()) {
            return ServiceResult.Error(COLLECTION_TAG_REQUIRED, ErrorKind.Invalid)
        }
        return when (collectionRepo.updateTag(collectionId, newTag, scope)) {
            CollectionRepository.TagUpdate.UPDATED -> ServiceResult.Success(true)
            CollectionRepository.TagUpdate.NOT_FOUND ->
                ServiceResult.Error("Collection '${collectionId}' not found", ErrorKind.NotFound)
            CollectionRepository.TagUpdate.TAG_TAKEN ->
                ServiceResult.Error("Collection with tag '$newTag' already exists", kind = ErrorKind.Conflict)
        }
    }

    /**
     * Atomically claims the next PENDING task in [batchId] (transitions it to RUNNING).
     * Returns null when no PENDING task remains, or when [buildId] (the claiming TeamCity build) has
     * ended; see TaskInstanceRepository.claimNextTaskInstance.
     */
    suspend fun claimNextTaskInstance(batchId: String, stage: ValidationStage, buildId: String? = null, scope: OwnerScope): TaskInstance? =
        taskInstanceRepo.claimNextTaskInstance(batchId, stage, buildId, scope)

    suspend fun createCollection(user: CallerIdentity.User, tag: String): ServiceResult<Collection> {
        if (tag.isBlank()) {
            return ServiceResult.Error(COLLECTION_TAG_REQUIRED, ErrorKind.Invalid)
        }
        val inserted = collectionRepo.createIfTagFree(tag, user.id, user.email)
        return if (inserted != null) ServiceResult.Success(inserted)
               else ServiceResult.Error("Collection with tag '$tag' already exists", ErrorKind.Conflict)
    }

    suspend fun listCollections(scope: OwnerScope): ServiceResult<List<Collection>> =
        ServiceResult.Success(collectionRepo.listAll(scope))

    suspend fun getCollectionById(collectionId: String, scope: OwnerScope): ServiceResult<Collection> =
        collectionRepo.findById(collectionId, scope)
            ?.let { ServiceResult.Success(it) }
            ?: ServiceResult.Error("Collection with id '$collectionId' not found", ErrorKind.NotFound)

    private fun inertFilterError(sections: PresetSections): String? =
        inertFilterError(inertFilters(sections.main, sections.repoSearch, sections.commitSearch, sections.prSearch))

    private fun inertFilterError(sections: SearchPresetSections): String? =
        inertFilterError(inertFilters(sections.main, sections.repoSearch, sections.commitSearch, sections.prSearch))

    private fun inertFilterError(inert: List<String>): String? =
        if (inert.isEmpty()) null
        else "These filters are on but not configured: ${inert.joinToString("; ")}. " +
            "Configure each one, or turn the filter off."

    /**
     * Only what the preset itself shows, e.g. a target on a volume the preset no longer mounts: the cleanup scripts and
     * host paths are checked where the pipeline runs. Switched off, nothing is checked, as the pipeline then ignores it.
     */
    private fun cacheHousekeepingProblems(sections: PresetSections): List<String> {
        val housekeeping = sections.executionValidation.cacheHousekeeping
        if (!housekeeping.enabled) return emptyList()
        return housekeeping.problems(sections.docker)
    }

    private fun cacheHousekeepingMessage(problems: List<String>) = "Cache housekeeping: ${problems.joinToString("; ")}"

    suspend fun createPreset(
        user: CallerIdentity.User,
        name: String,
        description: String?,
        sections: PresetSections,
    ): ServiceResult<Preset> {
        if (name.isBlank()) {
            return ServiceResult.Error(PRESET_NAME_REQUIRED, ErrorKind.Invalid)
        }
        // Names are unique per owner: only the caller's own presets can conflict.
        if (configRepo.findPresetByName(name, OwnerScope.Owners(listOf(user.id))) != null) {
            return ServiceResult.Error("Preset with name '$name' already exists", ErrorKind.Conflict)
        }
        inertFilterError(sections)?.let { return ServiceResult.Error(it, ErrorKind.Invalid) }
        val housekeepingProblems = cacheHousekeepingProblems(sections)
        if (housekeepingProblems.isNotEmpty()) return ServiceResult.Error(cacheHousekeepingMessage(housekeepingProblems), ErrorKind.Invalid)
        return ServiceResult.Success(configRepo.createPreset(name, description, sections, ownerId = user.id, ownerEmail = user.email))
    }

    suspend fun updatePreset(
        id: String,
        name: String,
        description: String?,
        sections: PresetSections,
        scope: OwnerScope,
    ): ServiceResult<Preset> {
        if (name.isBlank()) {
            return ServiceResult.Error(PRESET_NAME_REQUIRED, ErrorKind.Invalid)
        }
        // findById resolves presets only (snapshots never match), so a non-null result is already a
        // preset — no separate snapshot check is needed. The scope makes visibility = editability.
        val current = configRepo.findPresetById(id, scope)
            ?: return presetNotFound(id)
        // Names are unique per owner: a rename only conflicts within the preset's own owner.
        val existingWithName = configRepo.findPresetByName(name, scope)
        if (existingWithName != null && existingWithName.id != id &&
            existingWithName.ownerEmail == current.ownerEmail
        ) {
            return ServiceResult.Error("Preset with name '$name' already exists", ErrorKind.Conflict)
        }
        inertFilterError(sections)?.let { return ServiceResult.Error(it, ErrorKind.Invalid) }
        val housekeepingProblems = cacheHousekeepingProblems(sections)
        if (housekeepingProblems.isNotEmpty()) return ServiceResult.Error(cacheHousekeepingMessage(housekeepingProblems), ErrorKind.Invalid)
        val updated = configRepo.updatePreset(id, name, description, sections, scope)
            ?: return presetNotFound(id)
        return ServiceResult.Success(updated)
    }

    /**
     * Hard-deletes a preset. Runs and collections keep their own config snapshots, so removing a
     * preset never affects historical data. Snapshots themselves are not deletable, since the runs
     * and collections that consumed them must stay resolvable.
     */
    suspend fun deletePreset(id: String, scope: OwnerScope): ServiceResult<Unit> {
        // findById resolves presets only (snapshots never match), so a non-null result is already a
        // preset — no separate snapshot check is needed. The scope makes visibility = deletability.
        configRepo.findPresetById(id, scope)
            ?: return presetNotFound(id)
        if (!configRepo.deletePreset(id, scope)) {
            return presetNotFound(id)
        }
        return ServiceResult.Success(Unit)
    }

    suspend fun listPresets(scope: OwnerScope): ServiceResult<List<Preset>> {
        return ServiceResult.Success(configRepo.findAllPresets(scope))
    }

    suspend fun getPresetByName(name: String, scope: OwnerScope): ServiceResult<Preset> {
        val preset = configRepo.findPresetByName(name, scope)
            ?: return ServiceResult.Error("Preset with name '$name' not found", ErrorKind.NotFound)
        return ServiceResult.Success(preset)
    }

    suspend fun getConfigByPipelineRunId(runId: String, scope: OwnerScope): ServiceResult<RunConfig> {
        if (runRepo.findById(runId, scope) == null) {
            return ServiceResult.Error("Pipeline run with id '$runId' does not exist", ErrorKind.NotFound)
        }
        configRepo.findByPipelineRunId(runId, scope)?.let { return ServiceResult.Success(it) }

        return ServiceResult.Error(
            "No config for pipeline run '$runId': its config is missing a section its run type " +
                    "requires (that's a bug on the backend if this happens)",
            ErrorKind.NotFound
        )
    }

    suspend fun startSearch(
        user: CallerIdentity.User,
        scope: OwnerScope,
        collectionTarget: CollectionTarget,
        params: PipelineRunParameters,
        envParameters: RunEnvParameters? = null,
        presetSections: SearchPresetSections? = null,
        smokeMode: Boolean = false,
    ): ServiceResult<StartedRun> {
        if (smokeMode && !smokeModeEnabled) return ServiceResult.Error(SMOKE_MODE_DISABLED, ErrorKind.Invalid)
        val configSource = resolveRunConfigSource(scope, presetSections, params.presetName)
            ?: return ServiceResult.Error(noConfigMessage(params.presetName), ErrorKind.NotFound)
        val effectiveEnvParameters = if (smokeMode) {
            RunEnvParameters(smokeMode = true)
        } else {
            when (val resolved = resolveVerifiedRunEnvParameters(envParameters, configSource.main, BuildType.SEARCH)) {
                is ServiceResult.Success -> resolved.value
                is ServiceResult.Error -> return resolved
            }
        }

        // Only an inline config is checkable here; a named preset was already checked on save.
        presetSections?.let { inertFilterError(it)?.let { message -> return ServiceResult.Error(message, ErrorKind.Invalid) } }

        // Resolve the config before creating anything, so a bad request leaves no orphan collection.
        val runConfigId = createRunConfig(user, configSource, params.presetName)
            ?: return ServiceResult.Error(noConfigMessage(params.presetName), ErrorKind.NotFound)

        val collection = when (val resolved = resolveSearchCollection(user, scope, collectionTarget)) {
            is ServiceResult.Success -> resolved.value
            is ServiceResult.Error -> {
                configRepo.deleteRunConfig(runConfigId, scope)
                return resolved
            }
        }
        logger.info("Triggering TeamCity search build for collection='${collection.id}'")

        val pipelineRunId = runRepo.createNewRun(params, collection.id, runConfigId, RunType.SEARCH, user.id)
        logger.info("[run=$pipelineRunId] Created pipeline run in collection=${collection.id}")

        val tcBuildId = runCatching {
            teamCityClient.triggerSearchBuild(pipelineRunId, effectiveEnvParameters)
        }.onFailure { e ->
            if (e is CancellationException) throw e
        }.getOrElse { e ->
            discardRun(pipelineRunId, runConfigId, scope)
            return ServiceResult.Error("Failed to trigger TeamCity search build: ${e.message}", ErrorKind.ExternalFailure)
        }
        logger.info("[run=$pipelineRunId] TeamCity search build triggered: buildId=$tcBuildId")
        buildRepo.create(Build.queued(tcBuildId, teamCityClient.buildConfigId, pipelineRunId, null))

        return ServiceResult.Success(
            StartedRun(
                pipelineRunId = pipelineRunId,
                collectionId = collection.id,
                launchedBuildIds = listOf(tcBuildId),
            )
        )
    }

    private suspend fun resolveSearchCollection(
        user: CallerIdentity.User,
        scope: OwnerScope,
        target: CollectionTarget,
    ): ServiceResult<Collection> = when (target) {
        is CollectionTarget.UseExisting -> collectionRepo.findById(target.collectionId, scope)
            ?.let { ServiceResult.Success(it) }
            ?: ServiceResult.Error("No collection with id '${target.collectionId}' found", ErrorKind.NotFound)
        is CollectionTarget.CreateNew -> createCollection(user, target.collectionTag)
    }

    /**
     * Starts a validation run over the collection's tasks that the validation parameters select: its first pending
     * ones, or the ones chosen. A chosen task the run cannot take, because another run holds it or it is validated
     * already, is skipped; one the collection does not hold fails the whole request.
     */
    suspend fun startValidation(
        user: CallerIdentity.User,
        scope: OwnerScope,
        params: PipelineRunParameters,
        collectionId: String,
        envParameters: RunEnvParameters? = null,
        presetSections: ValidationPresetSections? = null,
        smokeMode: Boolean = false,
    ): ServiceResult<StartedRun> {
        if (smokeMode && !smokeModeEnabled) return ServiceResult.Error(SMOKE_MODE_DISABLED, ErrorKind.Invalid)
        val configSource = resolveRunConfigSource(scope, presetSections, params.presetName)
            ?: return ServiceResult.Error(noConfigMessage(params.presetName), ErrorKind.NotFound)
        val effectiveEnvParameters = if (smokeMode) {
            RunEnvParameters(smokeMode = true)
        } else {
            when (val resolved = resolveVerifiedRunEnvParameters(envParameters, configSource.main, BuildType.VALIDATION)) {
                is ServiceResult.Success -> resolved.value
                is ServiceResult.Error -> return resolved
            }
        }

        val validationParams = params.validationParameters
            ?: return ServiceResult.Error("validationParameters must be provided for a validation run", ErrorKind.Invalid)

        val collection = collectionRepo.findById(collectionId, scope)
            ?: return ServiceResult.Error("Collection with id '$collectionId' not found", ErrorKind.NotFound)

        val limits = BatchLimits.of()
        val chosen = validationParams.chosenTaskInstanceIds?.toSet()
        if (chosen != null) {
            val checked = checkChosenTasks(collection, chosen, limits, scope)
            if (checked is ServiceResult.Error) return checked
        }

        val plannedBatchSizes = when (val planned = planBatchSizes(collection, validationParams, limits)) {
            is ServiceResult.Success -> planned.value
            is ServiceResult.Error -> return planned
        }
        if (plannedBatchSizes.isEmpty()) return ServiceResult.Error(nothingToValidateMessage(collection, chosen), ErrorKind.Conflict)
        val runConfigId = createRunConfig(user, configSource, params.presetName)
            ?: return ServiceResult.Error(noConfigMessage(params.presetName), ErrorKind.NotFound)
        val runId = runRepo.createNewRun(params, collection.id, runConfigId, RunType.VALIDATION, user.id)

        val plannedTaskCount = plannedBatchSizes.sum()
        val reuse = if (params.reuseExistingTasks) {
            completeAlreadyValidated(runId, scope, taskInstanceRepo.findPendingIds(collection.id, plannedTaskCount, chosen))
        } else {
            ValidationReuse.NONE
        }
        // A reused task counts against the run's limit, like one it validates
        val remainingTaskCount = plannedTaskCount - reuse.completedCount
        val batchSizes = when {
            reuse.completedCount == 0 -> plannedBatchSizes
            remainingTaskCount == 0 -> emptyList()
            else -> splitEvenly(remainingTaskCount, chooseBuildCount(collection.id, remainingTaskCount, validationParams.maxParallelTeamCityBuilds, limits))
        }
        val tasksByBatch = fillNewBatchesWithPendingTasks(runId, collection.id, batchSizes, chosen)
        val takenCount = reuse.completedCount + tasksByBatch.values.sumOf(List<String>::size)
        val skipMessage = if (chosen != null && chosen.size > takenCount) skippedTasksMessage(chosen.size - takenCount, chosen.size) else null
        if (tasksByBatch.isEmpty()) {
            if (reuse.completedCount > 0) {
                return ServiceResult.Success(
                    StartedRun(
                        pipelineRunId = runId,
                        collectionId = collection.id,
                        launchedBuildIds = emptyList(),
                        reuseMessage = reuse.message,
                        skipMessage = skipMessage,
                    )
                )
            }
            discardRun(runId, runConfigId, scope)
            return ServiceResult.Error(nothingToValidateMessage(collection, chosen), ErrorKind.Conflict)
        }

        val launch = launchBuildsForBatches(runId, tasksByBatch.keys.toList(), effectiveEnvParameters, configSource.agentProfile)
        if (launch.buildIdsByBatch.isEmpty()) {
            releaseTasksAndDeleteBatches(tasksByBatch.keys.toList(), scope)
            discardRun(runId, runConfigId, scope)
            return ServiceResult.Error("All ${tasksByBatch.size} TeamCity validation builds failed to launch", ErrorKind.ExternalFailure)
        }
        releaseTasksAndDeleteBatches(launch.failedBatchIds, scope)
        recordLaunchedBuilds(runId, launch, tasksByBatch)

        return ServiceResult.Success(
            StartedRun(
                pipelineRunId = runId,
                collectionId = collection.id,
                launchedBuildIds = launch.buildIdsByBatch.values.toList(),
                batchIds = launch.buildIdsByBatch.keys.toList(),
                failedBatchIds = launch.failedBatchIds,
                reuseMessage = reuse.message,
                skipMessage = skipMessage,
            )
        )
    }

    private suspend fun checkChosenTasks(collection: Collection, chosen: Set<String>, limits: BatchLimits, scope: OwnerScope): ServiceResult<Unit> {
        if (chosen.isEmpty()) return ServiceResult.Error("taskInstanceIds must name at least one task", ErrorKind.Invalid)
        if (chosen.size > limits.maxTasksPerRun) {
            return ServiceResult.Error("${chosen.size} tasks were chosen, but a run validates at most ${limits.maxTasksPerRun}", ErrorKind.Invalid)
        }
        val missing = tasksNotInCollection(collection, chosen, scope)
        if (missing.isNotEmpty()) return ServiceResult.Error(notInCollectionMessage(collection, missing), ErrorKind.Invalid)
        return ServiceResult.Success(Unit)
    }

    private suspend fun tasksNotInCollection(collection: Collection, chosen: Set<String>, scope: OwnerScope): Set<String> =
        chosen - taskInstanceRepo.findInstanceIdsInCollection(collection.id, chosen, scope)

    private fun notInCollectionMessage(collection: Collection, missing: Set<String>): String {
        val named = missing.sorted().take(MAX_NAMED_TASKS).joinToString()
        val more = if (missing.size > MAX_NAMED_TASKS) " and ${missing.size - MAX_NAMED_TASKS} more" else ""
        return "${missing.size} of the chosen tasks are not in dataset '${collection.tag}': $named$more"
    }

    private fun nothingToValidateMessage(collection: Collection, chosen: Set<String>?) =
        if (chosen == null) noPendingTasksMessage(collection.tag)
        else "None of the ${chosen.size} chosen tasks is waiting for validation any more: they are validated already or in another validation run"

    private fun skippedTasksMessage(skippedCount: Int, chosenCount: Int) =
        "$skippedCount of the $chosenCount chosen tasks were skipped: they are validated already or in another validation run"

    private data class BuildLaunch(
        val buildIdsByBatch: Map<String, String>,
        val failedBatchIds: List<String>,
    )

    /** Creates the run's batches from pending tasks, returning the tasks of each; empty when none are left. */
    private suspend fun fillNewBatchesWithPendingTasks(
        runId: String,
        collectionId: String,
        batchSizes: List<Int>,
        chosen: Set<String>?,
    ): Map<String, List<String>> {
        val tasksByBatch = taskInstanceRepo.createBatchesWithPendingTasks(runId, collectionId, batchSizes, chosen)
        tasksByBatch.entries.forEachIndexed { i, (batchId, taskIds) ->
            logger.info("[run=$runId] Created batch $i (id=$batchId) with ${taskIds.size} tasks")
        }
        return tasksByBatch
    }

    private suspend fun launchBuildsForBatches(
        runId: String,
        batchIds: List<String>,
        envParameters: RunEnvParameters,
        agentProfile: AgentProfile,
    ): BuildLaunch {
        val buildIdsByBatch = linkedMapOf<String, String>()
        val failedBatchIds = mutableListOf<String>()
        for ((batchId, result) in triggerValidationBuilds(runId, batchIds, envParameters, agentProfile)) {
            result.fold(
                onSuccess = { tcBuildId ->
                    buildIdsByBatch[batchId] = tcBuildId
                    logger.info("[run=$runId] Triggered TC build $tcBuildId for batch $batchId")
                },
                onFailure = { e ->
                    logger.error("[run=$runId] Failed to trigger TC build for batch $batchId: ${e.message}", e)
                    failedBatchIds += batchId
                }
            )
        }
        return BuildLaunch(buildIdsByBatch, failedBatchIds)
    }

    /** Hands the batches' tasks back to the collection's unbatched pool, so the next run can take them. */
    private suspend fun releaseTasksAndDeleteBatches(batchIds: List<String>, scope: OwnerScope) {
        if (batchIds.isEmpty()) return
        taskInstanceRepo.resetBatchAssignments(batchIds)
        batchRepo.deleteAll(batchIds, scope)
    }

    private suspend fun recordLaunchedBuilds(runId: String, launch: BuildLaunch, tasksByBatch: Map<String, List<String>>) {
        val buildConfigId = teamCityClient.buildConfigId
        buildRepo.createAll(
            launch.buildIdsByBatch.map { (batchId, buildId) -> Build.queued(buildId, buildConfigId, runId, batchId) }
        )
        taskInstanceRepo.assignBatchesAndBuilds(
            emptyList(),
            launch.buildIdsByBatch.map { (batchId, buildId) -> tasksByBatch.getValue(batchId) to buildId },
        )
    }

    // ─── Execution validation memory ─────────────────────────────────────────

    suspend fun getValidatedTask(
        taskInstanceId: String,
        validationStrategy: ValidationStrategy,
    ): ServiceResult<ExecutionValidationMemoryStatus.Accepted> {
        val accepted = executionValidationMemoryRepo.findValidatedTask(taskInstanceId, validationStrategy)
            ?: return ServiceResult.Error("Task '$taskInstanceId' was never accepted under $validationStrategy", ErrorKind.NotFound)
        return ServiceResult.Success(accepted)
    }

    suspend fun getProjectSetupCommands(owner: String, repo: String): ServiceResult<ProjectSetupCommands> {
        val commands = executionValidationMemoryRepo.getProjectSetupCommands(owner, repo)
            ?: return ServiceResult.Error("No setup commands for '$owner/$repo'", ErrorKind.NotFound)
        return ServiceResult.Success(ProjectSetupCommands(owner, repo, commands))
    }

    suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands): ServiceResult<Unit> {
        executionValidationMemoryRepo.saveProjectSetupCommands(commands)
        return ServiceResult.Success(Unit)
    }

    /**
     * Deletes a run whose builds all failed to launch, with its config snapshot. The user was told the
     * run did not start, so nothing must keep pointing at it: a build TeamCity queued anyway despite
     * the failed request (a timeout, say) then finds no run and config, and fails at once instead of
     * writing into the dataset. The dataset itself stays; a retry reuses it.
     *
     * Safe only once the run has no build or batch rows left: `builds` and `validation_batches`
     * reference `pipeline_runs` with `ON DELETE RESTRICT`, so the database refuses the delete otherwise.
     */
    private suspend fun discardRun(runId: String, runConfigId: String, scope: OwnerScope) {
        runRepo.delete(runId, scope)
        configRepo.deleteRunConfig(runConfigId, scope)
        logger.info("[run=$runId] Discarded: no TeamCity build launched")
    }

    /**
     * Null when no sections were sent inline and [presetName] names no preset in [scope]. Resolved
     * before any other check: the source's LLM backend decides which credential is mandatory.
     */
    private suspend fun resolveRunConfigSource(
        scope: OwnerScope,
        presetSections: RunPresetSections?,
        presetName: String,
    ): RunConfigSource? =
        if (presetSections != null) RunConfigSource.Inline(presetSections)
        else configRepo.findPresetByName(presetName, scope)?.let { RunConfigSource.FromPreset(it) }

    /**
     * Gives the run its own config and returns its id: either the inline sections, stored under
     * [presetName], or a copy of the preset. Null only when the preset was deleted after
     * [resolveRunConfigSource] found it.
     */
    private suspend fun createRunConfig(
        user: CallerIdentity.User,
        source: RunConfigSource,
        presetName: String,
    ): String? = when (source) {
        is RunConfigSource.Inline -> configRepo.createRunConfig(source.sections, presetName, ownerId = user.id)
        is RunConfigSource.FromPreset -> configRepo.copyIntoRunConfig(source.preset.id, ownerId = user.id)
    }

    /**
     * How many tasks each of the run's batches should get, none when no task is pending, or the error the
     * request is rejected with.
     *
     * The pending tasks are only counted here, before anything is locked: the count decides whether
     * to reject the request and how to split it. Which tasks the run actually gets is decided later
     * by [fillNewBatchesWithPendingTasks], which may find fewer.
     */
    private suspend fun planBatchSizes(
        collection: Collection,
        validationParams: ValidationParameters,
        limits: BatchLimits,
    ): ServiceResult<List<Int>> {
        outOfRangeLimitError(validationParams, limits)?.let { return ServiceResult.Error(it, ErrorKind.Invalid) }

        val taskCount = countPendingTasksForPlanning(collection.id, validationParams, limits)
        if (taskCount == 0) {
            logger.warn("[collection=${collection.id}] No pending tasks found for validation")
            return ServiceResult.Success(emptyList())
        }
        tooFewBuildsError(taskCount, validationParams.maxParallelTeamCityBuilds, limits)?.let { return ServiceResult.Error(it, ErrorKind.Invalid) }

        val buildCount = chooseBuildCount(collection.id, taskCount, validationParams.maxParallelTeamCityBuilds, limits)
        return ServiceResult.Success(splitEvenly(taskCount, buildCount))
    }

    private fun outOfRangeLimitError(validationParams: ValidationParameters, limits: BatchLimits): String? {
        val requestedTasks = validationParams.maxTasksToValidate
        if (requestedTasks != null && requestedTasks !in 1..limits.maxTasksPerRun) {
            return "tasks.count=$requestedTasks is outside 1..${limits.maxTasksPerRun}"
        }
        val requestedBuilds = validationParams.maxParallelTeamCityBuilds
        if (requestedBuilds != null && requestedBuilds !in 1..limits.maxParallelBuilds) {
            return "maxParallelTeamCityBuilds=$requestedBuilds is outside 1..${limits.maxParallelBuilds}"
        }
        return null
    }

    // An absent ceiling means "whatever is pending", which is still only ever as much of it as one run may hold.
    private suspend fun countPendingTasksForPlanning(collectionId: String, validationParams: ValidationParameters, limits: BatchLimits): Int =
        taskInstanceRepo.findPendingIds(
            collectionId,
            limit = validationParams.maxTasksToValidate ?: limits.maxTasksPerRun,
            among = validationParams.chosenTaskInstanceIds,
        ).size

    private fun tooFewBuildsError(taskCount: Int, requestedBuilds: Int?, limits: BatchLimits): String? {
        val requiredBuilds = ceilDiv(taskCount, limits.maxTasksPerBatch)
        if (requestedBuilds == null || requestedBuilds >= requiredBuilds) return null
        return "$taskCount tasks need at least $requiredBuilds parallel TeamCity builds: a batch " +
            "holds at most ${limits.maxTasksPerBatch} tasks, and maxParallelTeamCityBuilds=$requestedBuilds " +
            "would make them larger than that"
    }

    private fun chooseBuildCount(collectionId: String, taskCount: Int, requestedBuilds: Int?, limits: BatchLimits): Int {
        val buildCount = requestedBuilds ?: recommendedBuilds(taskCount, limits).also {
            logger.info("[collection=$collectionId] No maxParallelTeamCityBuilds given, splitting $taskCount tasks over $it builds")
        }
        if (buildCount > taskCount) {
            logger.info("[collection=$collectionId] Only $taskCount pending tasks, reducing parallel builds to $taskCount")
        }
        return buildCount.coerceAtMost(taskCount)
    }

    private sealed interface RunConfigSource {
        val main: MainConfig

        /** The agents the run's validation builds go to. */
        val agentProfile: AgentProfile

        data class Inline(val sections: RunPresetSections) : RunConfigSource {
            override val main: MainConfig get() = sections.main

            // Search sections carry no validation section, and search builds always run on standard agents.
            override val agentProfile: AgentProfile
                get() = (sections as? ValidationPresetSections)?.executionValidation?.agentProfile ?: AgentProfile.STANDARD
        }

        data class FromPreset(val preset: Preset) : RunConfigSource {
            override val main: MainConfig get() = preset.main
            override val agentProfile: AgentProfile get() = preset.executionValidation.agentProfile
        }
    }

    /**
     * Completes those of [taskIds] that were already accepted under the run's validation strategy
     * — by any run, for any collection — with that acceptance's results, so no build is launched for
     * them. When the run saves images and an acceptance has none, its task keeps the results and only
     * waits for the image bake, which a build of this run does.
     */
    private suspend fun completeAlreadyValidated(runId: String, scope: OwnerScope, taskIds: List<String>): ValidationReuse {
        val validation = (configRepo.findByPipelineRunId(runId, scope) as? ValidationConfigSections)?.executionValidation
            ?: return ValidationReuse.NONE
        val strategy = validation.validationStrategy
        val needsImage = validation.imageSaver.method != ImageSavingMethod.NONE
        val reuse = taskInstanceRepo.completeFromValidatedTasks(taskIds, strategy, validation.cloneMethod, needsImage)
        if (reuse.completed.isEmpty() && reuse.waitingForBake.isEmpty()) return ValidationReuse.NONE
        logger.info(
            "[run=$runId] Reused the $strategy results of ${reuse.completed.size + reuse.waitingForBake.size} out of " +
                "${taskIds.size} tasks, ${reuse.waitingForBake.size} of them to bake their image"
        )
        val messages = listOfNotNull(
            reuse.completed.size.takeIf { it > 0 }?.let {
                "$it out of ${taskIds.size} tasks were already accepted under $strategy, so their results were reused instead of validating them again"
            },
            reuse.waitingForBake.size.takeIf { it > 0 }?.let {
                "$it were accepted under $strategy without an image, so only their image is baked"
            },
        )
        return ValidationReuse(completedCount = reuse.completed.size, message = messages.joinToString("; "))
    }

    private data class ValidationReuse(
        val completedCount: Int,
        val message: String?,
    ) {
        companion object {
            val NONE = ValidationReuse(completedCount = 0, message = null)
        }
    }

    /**
     * How a run is split when the request names no build count.
     *
     * [BatchLimits.maxTasksPerBatch] is a safety ceiling, not a good batch size: filling it makes every
     * run wait for its slowest build. So this aims a build at [BatchLimits.targetBuildMinutes]
     * instead and then clamps into the range the task count leaves — never so few builds that a
     * batch breaks the ceiling, and never so many that batches fall under [MIN_TASKS_PER_BATCH],
     * where a build spends more time setting itself up than validating.
     *
     * The launcher offers the same number as its recommendation; keep the two in step
     * (frontend/src/lib/validationBatching.ts).
     */
    private fun recommendedBuilds(taskCount: Int, limits: BatchLimits): Int {
        val fewest = ceilDiv(taskCount, limits.maxTasksPerBatch)
        val most = minOf(limits.maxParallelBuilds, taskCount / MIN_TASKS_PER_BATCH).coerceAtLeast(fewest)
        return ceilDiv(taskCount, limits.targetBuildMinutes / limits.minutesPerTask).coerceIn(fewest, most)
    }

    private fun ceilDiv(dividend: Int, divisor: Int): Int = (dividend + divisor - 1) / divisor

    private fun presetNotFound(id: String) = ServiceResult.Error("Preset with id '$id' not found", ErrorKind.NotFound)

    private fun noPendingTasksMessage(collectionTag: String) =
        "Dataset '$collectionTag' has no tasks waiting for validation: every task is already validated or in validation"

    private fun splitEvenly(total: Int, parts: Int): List<Int> =
        List(parts) { i -> total / parts + if (i < total % parts) 1 else 0 }

    private suspend fun triggerValidationBuilds(
        pipelineRunId: String,
        batchIds: List<String>,
        envParameters: RunEnvParameters,
        agentProfile: AgentProfile,
    ): List<Pair<String, Result<String>>> = coroutineScope {
        batchIds.map { validationBatchId ->
            async {
                validationBatchId to runCatching {
                    teamCityClient.triggerValidationBuild(pipelineRunId, validationBatchId, envParameters, agentProfile)
                }
            }
        }.awaitAll()
    }

    /**
     * [resolveRunEnvParameters], then a live request with each token the build will use: a token that is
     * present but expired would otherwise only fail inside the build, after it queued and set up.
     */
    private suspend fun resolveVerifiedRunEnvParameters(
        provided: RunEnvParameters?,
        main: MainConfig,
        buildType: BuildType,
    ): ServiceResult<RunEnvParameters> {
        val resolved = when (val result = resolveRunEnvParameters(provided, main, buildType)) {
            is ServiceResult.Success -> result.value
            is ServiceResult.Error -> return result
        }
        val failed = tokenVerifier.failedChecks(tokensToVerify(main, buildType, resolved), resolved)
        if (failed.isNotEmpty()) {
            return ServiceResult.Error(tokenCheckFailedMessage(failed), ErrorKind.Invalid, ErrorCodes.TOKEN_CHECK_FAILED)
        }
        return ServiceResult.Success(resolved)
    }

    /**
     * Resolves the effective [RunEnvParameters] for a run. Credentials and the other parameters are
     * resolved each field independently: a field is taken from the request when non-blank, otherwise from
     * the orchestrator's [defaultEnvParameters] (local-run env fallback). The mandatory fields are
     * the LiteLLM credential and, for a search build, the token of each
     * GitHub or YouTrack service [main] reads: repositories, code changes and issues are fetched only
     * during search, while validation only clones. If one resolves to blank the request is rejected. Everything else is optional and left blank when absent
     * everywhere.
     */
    private fun resolveRunEnvParameters(
        provided: RunEnvParameters?,
        main: MainConfig,
        buildType: BuildType,
    ): ServiceResult<RunEnvParameters> {
        fun pick(request: SecretToken?, fallback: SecretToken): SecretToken =
            request?.takeIf { !it.isBlank() } ?: fallback

        val litellmToken = pick(provided?.litellmToken, defaultEnvParameters.litellmToken)
        if (litellmToken.isBlank()) return ServiceResult.Error(MISSING_LITELLM_TOKEN, ErrorKind.Invalid)
        val litellmBaseUrl = provided?.litellmBaseUrl?.takeIf { it.isNotBlank() }
            ?: defaultEnvParameters.litellmBaseUrl
        if (litellmBaseUrl.isBlank()) return ServiceResult.Error(MISSING_LITELLM_BASE_URL, ErrorKind.Invalid)
        val githubToken = pick(provided?.githubToken, defaultEnvParameters.githubToken)
        val youtrackToken = pick(provided?.youtrackToken, defaultEnvParameters.youtrackToken)
        if (buildType == BuildType.SEARCH) {
            if (main.readsGitHub() && githubToken.isBlank()) return ServiceResult.Error(MISSING_GITHUB_TOKEN, ErrorKind.Invalid)
            if (main.issueSystem.provider == IssueSystemId.YOUTRACK) {
                if (main.issueSystem.url.isNullOrBlank()) return ServiceResult.Error(MISSING_YOUTRACK_URL, ErrorKind.Invalid)
                if (youtrackToken.isBlank()) return ServiceResult.Error(MISSING_YOUTRACK_TOKEN, ErrorKind.Invalid)
            }
        }

        val resolved = RunEnvParameters(
            githubToken = githubToken,
            litellmToken = litellmToken,
            litellmBaseUrl = litellmBaseUrl,
            youtrackToken = youtrackToken,
            jiraToken = provided?.jiraToken ?: SecretToken(""),
        )
        return ServiceResult.Success(resolved)
    }

    companion object {
        /**
         * The tokens [resolveRunEnvParameters] makes mandatory, plus a Jira token when the request brought one:
         * Jira instances that serve their issues publicly need none, so a search without one reads them anonymously.
         */
        private fun tokensToVerify(main: MainConfig, buildType: BuildType, envParameters: RunEnvParameters): List<RunToken> =
            buildList {
                add(RunToken.Llm)
                if (buildType != BuildType.SEARCH) return@buildList
                if (main.readsGitHub()) add(RunToken.GitHub)
                when (main.issueSystem.provider) {
                    IssueSystemId.YOUTRACK -> add(RunToken.YouTrack(checkNotNull(main.issueSystem.url)))
                    IssueSystemId.JIRA -> if (!envParameters.jiraToken.isBlank()) add(RunToken.Jira(main.issueSystem.jiraUrl))
                    else -> Unit
                }
            }

        private fun MainConfig.readsGitHub() = vcs == VcsId.GITHUB || issueSystem.provider == IssueSystemId.GITHUB


        private fun noConfigMessage(presetName: String): String =
            "No config to run with: no preset named '$presetName' exists, and no config sections were sent inline"

        private const val COLLECTION_TAG_REQUIRED =
            "collectionTag must not be blank: a dataset is addressed by name, and one without a " +
                "name can be neither added, nor validated afterwards"
        private const val PRESET_NAME_REQUIRED = "Preset name must not be blank"
        private const val MISSING_GITHUB_TOKEN =
            "No token githubToken: a search run on GitHub-hosted repositories or GitHub issues needs a GitHub token"
        private const val MISSING_LITELLM_TOKEN = "No token litellmToken: a run needs a LiteLLM token"
        private const val MISSING_LITELLM_BASE_URL = "No litellmBaseUrl configured for the LiteLLM service"
        private const val MISSING_YOUTRACK_TOKEN =
            "No token youtrackToken: a search run reading YouTrack issues needs a YouTrack token"
        private const val MISSING_YOUTRACK_URL = "No issue_system.url configured for the YouTrack instance"
        private const val SMOKE_MODE_DISABLED = "Smoke mode is not enabled in this environment"

        /**
         * How many of the chosen tasks should appear in error message by name; the rest are just represented as a left count.
         */
        private const val MAX_NAMED_TASKS = 5

        /**
         * Outdated setting, which used to balance the minimum time build's setup takes. Now left out for
         * the code quality purposes.
         */
        const val MIN_TASKS_PER_BATCH = 1
    }
}

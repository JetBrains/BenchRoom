package org.jetbrains.research.benchmark.assistant.orchestrator.api

import org.jetbrains.research.benchmark.assistant.common.model.request.SaveStageResultsRequest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DatasetType
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.model.request.*
import org.jetbrains.research.benchmark.assistant.common.model.request.*
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.*
import org.jetbrains.research.benchmark.assistant.orchestrator.service.*
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.callerContext
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.callerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.callerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.callerUser
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page

/**
 * Defines the REST API routes for the orchestrator.
 *
 * A route that returns a list must page (see `resolvePageParams`): task rows carry whole patches,
 * and an unbounded one sizes its response by the collection rather than by the request.
 *
 * ### Collections
 * - POST `/api/collections` - Create a collection. `tag` is its name and is required; 409 when the
 *   caller already owns a collection of that name.
 * - GET `/api/collections` - List all collections, newest first
 * - GET `/api/collections/{collectionId}` - Get one collection by id
 * - PUT `/api/collections/{collectionId}` - Update the collection's tag
 * - GET `/api/collections/{collectionId}/dataset` - Download the collection as a dataset file,
 *   optionally `?status=` to export only tasks in that state. Served as an attachment and written
 *   a page at a time, so no caller assembles it. `?format=harbor` downloads the accepted tasks as a
 *   zip of Harbor task directories instead (`status` may then only be SUCCESS), leaving out the ones
 *   that cannot be converted.
 * - GET `/api/collections/{collectionId}/dataset/harbor-check` - The accepted tasks the Harbor
 *   download leaves out, and why.
 *
 * ### Presets
 * - POST `/api/presets` - Create a new preset
 * - PUT `/api/presets/{id}` - Replace an existing preset with the submitted one
 * - DELETE `/api/presets/{id}` - Delete a preset. Runs and collections keep their own config
 *   snapshots, so historical data is unaffected.
 * - GET `/api/presets` - List the presets
 * - GET `/api/presets/name/{name}` - Get a preset by name
 * - GET `/api/presets/built-in` - List the built-in presets, built from the preset files the orchestrator ships:
 *   `default`, and presets for repository types whose settings the preset editor cannot set. They are not
 *   stored, so they have no id.
 *
 * ### Pipeline Runs
 * - POST `/api/runs/search` - Start a search run into the collection its `collectionTarget` names:
 *   an existing one by id, or a new one by name (409 when the caller already owns that name).
 * - POST `/api/runs/validation` - Start a validation run over the tasks of `collectionId` that `tasks` selects:
 *   `first_pending` takes the first `count` pending ones, `chosen` the ones `taskInstanceIds` names. A chosen
 *   one another run holds or that is validated already is skipped, and `message` counts them; 400 when the
 *   collection does not hold one. 409 when no task is left to take.
 * - GET `/api/runs` - List recent pipeline runs
 * - GET `/api/runs/tag/{tagId}` - Get runs for tag
 * - GET `/api/runs/{id}/config` - Get the config a run was launched with
 * - GET `/api/runs/{id}` - Get a pipeline run by ID
 * - GET `/api/runs/{id}/jobs` - Get validation jobs for a run
 * - PUT `/api/builds/{id}/status` - Worker callback updating a TeamCity build's state
 *
 * Stopping, restarting, pausing and resuming builds, and the TeamCity webhook, live in
 * BuildControlEndpoints.kt.
 *
 * ### Task Instances
 * Each collection holds its own copy of a task, so every write names the collection it applies to.
 * Writes are for service accounts (the workers and manual imports) only, except removal.
 *
 * - DELETE `/api/collections/{collectionId}/task-instances/{instanceId}` - Remove the task from the collection,
 *   whatever its status. Owner only. The next search of the collection finds it again.
 * - POST `/api/task-instances` - Add task instances to a collection. A task the collection already
 *   holds is kept as it is. `searchRunId`, when set, records the search run that found them, unless that run
 *   has `tracksFoundTasks` false; it must write to the same collection.
 * - PUT `/api/task-instances` - Update the content and results of a collection's task instances
 *   (status is not affected)
 * - PUT `/api/task-instances/{instanceId}/status` - Move the task a worker claimed from its batch (`batchId`) to a
 *   new status. Refused with 410 Gone once the task is no longer RUNNING in that batch, e.g. it was removed from the
 *   collection.
 * - PUT `/api/task-instances/{instanceId}/outcome` - Complete the task a worker claimed (`batchId`) with its
 *   validation outcome: status, strategy, results and the validated `task`'s content in one write, and
 *   an acceptance also kept for reuse by other runs. Refused with 410 Gone like the status.
 * - PUT `/api/task-instances/{instanceId}/stage-results` - Save what a validation stage found for the task a worker
 *   claimed (`batchId`), which then waits for the next stage. Refused with 410 Gone like the status.
 * - POST `/api/task-instances/batch/{batchId}/claim` - Atomically claim next PENDING task in batch waiting for
 *   `?stage=`, a required [ValidationStage]. The worker's writes for it name the batch.
 *   `?buildId=` is the claiming TeamCity build: no claim succeeds once that build has ended, and the
 *   claimed task is recorded as that build's.
 * - GET `/api/task-instances/{id}` - Get task instance by ID, as the caller's collection that last
 *   touched it sees it
 * - GET `/api/task-instances/batch/{batchId}` - Get task instances by batch ID, optionally `?status=`.
 *   Paged: `?limit=` (default 100, max 500) and `?offset=`, unpaged total in `X-Total-Count`.
 * - GET `/api/task-instances/batch/{batchId}/count` - Count those instances without fetching them
 * - GET `/api/task-instances/batch/{batchId}/summaries` - Paged table fields only; same status/limit/offset parameters
 * - GET `/api/task-instances/batch/{batchId}/stats` - How many of the batch's tasks are in each status, in total,
 *   and from how many repositories. Counted in the database, without fetching the tasks.
 * - GET `/api/task-instances/collection/{collectionId}` - Get a collection's task instances, optionally `?status=`.
 *   Paged: `?limit=` (default 100, max 500) and `?offset=`, unpaged total in `X-Total-Count`.
 * - GET `/api/task-instances/collection/{collectionId}/count` - Count those instances without fetching them
 * - GET `/api/task-instances/collection/{collectionId}/repositories` - The repositories of those instances, each
 *   once, optionally `?status=`: what the run dialog checks a validation run's settings against.
 * - GET `/api/task-instances/collection/{collectionId}/contains/{instanceId}` - Whether the collection
 *   already holds the task, in any state. What search deduplicates against.
 * - GET `/api/task-instances/collection/{collectionId}/summaries` - Paged table fields only; same status/limit/offset parameters
 * - GET `/api/task-instances/collection/{collectionId}/validation-candidates` - Paged table fields of the PENDING tasks a new
 *   validation run may take: those in no run's batch, and those left in a batch whose newest build stopped or failed.
 *   Same limit/offset parameters.
 * - GET `/api/task-instances/collection/{collectionId}/stats` - The same counts for the collection's tasks
 * - GET `/api/task-instances/search-run/{runId}/summaries` - Paged table fields of the tasks that search run found;
 *   same status/limit/offset parameters. Empty for a run without `tracksFoundTasks`.
 * - GET `/api/task-instances/search-run/{runId}/stats` - The same counts for the tasks that search run found
 *
 * ### Execution validation memory
 * - GET `/api/execution-validation-memory/{taskInstanceId}/{validationStrategy}` - Get the results
 *   of the latest acceptance of this task under this strategy, in whichever collection, as an
 *   "accepted" ExecutionValidationMemoryStatus; 404 if it was never accepted. Written only by
 *   `/api/task-instances/{instanceId}/outcome`.
 * - GET `/api/execution-validation-memory/setup-commands/{owner}/{repo}` - Get the cached setup
 *   commands for a repo, 404 if nothing.
 * - PUT `/api/execution-validation-memory/setup-commands` - Save (overwrite) the setup commands
 *   for a repo. Body is a ProjectSetupCommands.
 *
 * ### System
 * - GET `/api/health/live` - Liveness probe; always returns 200 if the process is up.
 * - GET `/api/health/ready` - Readiness probe; returns 200 when all critical dependencies
 *   are reachable, or 503 otherwise.
 * - GET `/api/me` - Email of the authenticated caller (the dev fallback when AUTH_ENABLED=false).
 */
fun Application.configureEndpoints(
    runService: PipelineRunService,
    orchestratorService: OrchestratorService,
    healthChecker: HealthChecker,
) {
    routing {
        route("/api") {
            configureCollectionRoutes(orchestratorService, runService)
            configurePresetRoutes(orchestratorService)
            configureRunRoutes(orchestratorService, runService)
            configureTaskInstanceRoutes(orchestratorService, runService)
            configureExecutionValidationMemoryRoutes(orchestratorService)
            configureHealthRoutes(healthChecker)
            configureUserInfoRoutes()
        }
    }
}

private fun Route.configureHealthRoutes(healthChecker: HealthChecker) {
    route("/health") {
        get("/live") {
            call.respond(StatusResponse("ok"))
        }

        get("/ready") {
            when (val result = healthChecker.checkReadiness()) {
                is ReadinessResult.Ready -> call.respond(StatusResponse("ok"))
                is ReadinessResult.Unavailable -> call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    StatusResponse("unavailable", reason = result.reason),
                )
            }
        }
    }
}

private fun Route.configureUserInfoRoutes() {
    get("/me") {
        when (val identity = call.callerIdentity) {
            is CallerIdentity.User -> call.respond(MeResponse(email = identity.email, role = identity.role))
            is CallerIdentity.Service -> call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("Service accounts do not have a user profile"),
            )
        }
    }
}

private fun Route.configureCollectionRoutes(orchestratorService: OrchestratorService, runService: PipelineRunService) {
    route("/collections") {
        userOnly {
            post {
                val request = call.receive<CreateCollectionRequest>()
                when (val result = orchestratorService.createCollection(call.callerUser, request.tag)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.Created, result.value)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            delete("/{collectionId}/task-instances/{instanceId}") {
                val collectionId = call.parameters["collectionId"]!!
                val instanceId = call.parameters["instanceId"]!!
                when (val result = orchestratorService.removeTaskInstance(collectionId, instanceId, call.callerUser)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.NoContent)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }
        }

        get {
            when (val result = orchestratorService.listCollections(call.callerScope)) {
                is ServiceResult.Success -> call.respond(result.value)
                is ServiceResult.Error -> call.respond(HttpStatusCode.InternalServerError, ErrorResponse(result.message))
            }
        }

        get("/{collectionId}") {
            val collectionId = call.parameters["collectionId"]!!
            when (val result = orchestratorService.getCollectionById(collectionId, call.callerScope)) {
                is ServiceResult.Success -> call.respond(result.value)
                is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
            }
        }

        userOnly {
            put("/{collectionId}") {
                val collectionId = call.parameters["collectionId"]!!
                val request = call.receive<UpdateCollectionTagRequest>()
                when (val result = orchestratorService.updateCollectionTag(collectionId, request.newTag, call.callerScope)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.OK, result.value)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }
        }

        // An attachment so the browser downloads it, written a page at a time (see PagedTaskExport).
        get("/{collectionId}/dataset") {
            val collection = call.resolveCollection(orchestratorService) ?: return@get
            val format: Result<DatasetType> = call.resolveDatasetFormatParam()
            if (format.isFailure) return@get
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            if (status.isFailure) return@get
            when (format.getOrThrow()) {
                DatasetType.JSON -> call.respondJsonDataset(runService, collection, status.getOrNull())
                DatasetType.HARBOR -> call.respondHarborDataset(runService, collection, status.getOrNull())
            }
        }

        get("/{collectionId}/dataset/harbor-check") {
            val collection = call.resolveCollection(orchestratorService) ?: return@get
            val export = HarborDatasetExport.forCollection(runService, collection.id, call.callerScope)
            call.respond(HarborExportCheckResponse(export.unconvertibleTasks()))
        }
    }
}

private fun Route.configurePresetRoutes(orchestratorService: OrchestratorService) {
    route("/presets") {
        userOnly {
            post {
                val request = call.receive<SavePresetRequest>()
                when (val result = orchestratorService.createPreset(call.callerUser, request.name, request.description, request.toPresetSections())) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.Created, result.value)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            put("/{id}") {
                val id = call.parameters["id"]!!
                val request = call.receive<SavePresetRequest>()
                when (val result = orchestratorService.updatePreset(id, request.name, request.description, request.toPresetSections(), call.callerScope)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.OK, result.value)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            delete("/{id}") {
                val id = call.parameters["id"]!!
                when (val result = orchestratorService.deletePreset(id, call.callerScope)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.NoContent)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }
        }

        get {
            when (val result = orchestratorService.listPresets(call.callerScope)) {
                is ServiceResult.Success -> call.respond(result.value)
                is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
            }
        }

        get("/name/{name}") {
            val name = call.parameters["name"]!!
            when (val result = orchestratorService.getPresetByName(name, call.callerScope)) {
                is ServiceResult.Success -> call.respond(result.value)
                is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
            }
        }

        get("/built-in") {
            call.respond(BuiltInPresets.all)
        }

    }
}

private fun Route.configureRunRoutes(orchestratorService: OrchestratorService, runService: PipelineRunService) {
    route("/runs") {
        userOnly {
            post("/search") {
                val request = call.receive<StartSearchRunRequest>()
                when (val result = orchestratorService.startSearch(
                    user = call.callerUser,
                    scope = call.callerScope,
                    collectionTarget = request.collectionTarget,
                    params = request.toPipelineRunParameters(),
                    envParameters = request.envParameters,
                    presetSections = request.config,
                    smokeMode = request.smokeMode,
                )) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.Created, result.value.toResponse())
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message, result.code))
                }
            }

            post("/validation") {
                val request = call.receive<StartValidationRunRequest>()
                when (val result = orchestratorService.startValidation(
                    user = call.callerUser,
                    scope = call.callerScope,
                    params = request.toPipelineRunParameters(),
                    collectionId = request.collectionId,
                    envParameters = request.envParameters,
                    presetSections = request.config,
                    smokeMode = request.smokeMode,
                )) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.Created, result.value.toResponse())
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message, result.code))
                }
            }
        }

        get {
            val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 20
            val runs = runService.listRecentRuns(call.callerScope, limit)
            call.respond(runs)
        }

        get("/tag/{tagId}") {
            val tagId = call.parameters["tagId"]!!
            val runs = runService.listRunsByTag(tagId, call.callerScope)
            call.respond(runs)
        }

        route("/{id}") {
            get {
                val id = call.parameters["id"]!!
                val run = runService.getRun(id, call.callerScope)
                if (run == null) {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Run not found"))
                } else {
                    call.respond(run)
                }
            }

            get("/config") {
                val id = call.parameters["id"]!!
                when (val result = orchestratorService.getConfigByPipelineRunId(id, call.callerScope)) {
                    is ServiceResult.Success -> call.respond(result.value)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            get("/jobs") {
                val id = call.parameters["id"]!!
                val jobs = runService.getValidationJobs(id, call.callerScope)
                call.respond(jobs)
            }
        }
    }

    serviceOnly("teamcity") {
        put("/builds/{id}/status") {
            val buildId = call.parameters["id"]!!
            val request = call.receive<UpdateBuildStatusRequest>()
            if (orchestratorService.updateBuildState(buildId, request.status, request.errorMessage, call.callerScope)) {
                call.respond(HttpStatusCode.OK)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Build '$buildId' not found"))
            }
        }
    }
}

private fun Route.configureTaskInstanceRoutes(orchestratorService: OrchestratorService, runService: PipelineRunService) {
    route("/task-instances") {
        serviceOnly {
            post {
                val request = call.receive<UploadTaskInstancesRequest>()
                when (val result = orchestratorService.uploadTaskInstances(request.collectionId, request.items, call.callerScope, request.searchRunId)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.Created, UploadTaskInstancesResponse(result.value))
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            put {
                val request = call.receive<UpdateTaskInstancesRequest>()
                when (val result = orchestratorService.updateTaskInstances(request.collectionId, request.items, call.callerScope)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.OK, UpdateTaskInstancesResponse(result.value))
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            put("/{instanceId}/stage-results") {
                val instanceId = call.parameters["instanceId"]!!
                val request = call.receive<SaveStageResultsRequest>()
                if (request.item.instanceId != instanceId) {
                    return@put call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse("The body is task '${request.item.instanceId}', not '$instanceId'"),
                    )
                }
                when (val result = orchestratorService.saveStageResults(request.collectionId, request.batchId, request.item, call.callerScope)) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.OK)
                    is ServiceResult.Error -> call.respond(HttpStatusCode.Gone, ErrorResponse(result.message))
                }
            }

            put("/{instanceId}/status") {
                val instanceId = call.parameters["instanceId"]!!
                val request = call.receive<UpdateTaskInstanceStatusRequest>()
                when (val result = orchestratorService.updateTaskInstanceStatus(
                    collectionId = request.collectionId,
                    taskInstanceId = instanceId,
                    batchId = request.batchId,
                    newStatus = request.status,
                    scope = call.callerScope,
                    newAttemptNumber = request.attempt,
                )) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.OK)
                    // Gone, whatever the kind: the worker drops the task's result on it
                    is ServiceResult.Error -> call.respond(HttpStatusCode.Gone, ErrorResponse(result.message))
                }
            }

            put("/{instanceId}/outcome") {
                val instanceId = call.parameters["instanceId"]!!
                val request = call.receive<RecordValidationOutcomeRequest>()
                val forOtherTask = listOfNotNull(request.outcome.taskInstanceId, request.task?.instanceId).firstOrNull { it != instanceId }
                if (forOtherTask != null) {
                    return@put call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse("The outcome is for '$forOtherTask', not '$instanceId'"),
                    )
                }
                when (val result = orchestratorService.recordValidationOutcome(
                    collectionId = request.collectionId,
                    batchId = request.batchId,
                    outcome = request.outcome,
                    validatedTask = request.task,
                    scope = call.callerScope,
                )) {
                    is ServiceResult.Success -> call.respond(HttpStatusCode.OK)
                    is ServiceResult.Error -> call.respond(HttpStatusCode.Gone, ErrorResponse(result.message))
                }
            }
        }

        get("/batch/{batchId}") {
            val batchId = call.parameters["batchId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            val page: Result<Page> = call.resolvePageParams()
            if (status.isSuccess && page.isSuccess) {
                call.respondPage(
                    items = runService.getTaskInstancesByBatchId(batchId, call.callerScope, status.getOrNull(), page.getOrThrow()),
                    total = runService.countTaskInstancesByBatchId(batchId, call.callerScope, status.getOrNull()),
                )
            }
        }

        get("/batch/{batchId}/summaries") {
            val batchId = call.parameters["batchId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            val page: Result<Page> = call.resolvePageParams()
            if (status.isSuccess && page.isSuccess) {
                call.respondPage(
                    items = runService.getTaskSummariesByBatchId(batchId, call.callerScope, status.getOrNull(), page.getOrThrow()),
                    total = runService.countTaskInstancesByBatchId(batchId, call.callerScope, status.getOrNull()),
                )
            }
        }

        get("/batch/{batchId}/stats") {
            val batchId = call.parameters["batchId"]!!
            call.respond(runService.taskInstanceStatsByBatchId(batchId, call.callerScope))
        }

        get("/batch/{batchId}/count") {
            val batchId = call.parameters["batchId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            if (status.isSuccess) {
                call.respond(CountResponse(runService.countTaskInstancesByBatchId(batchId, call.callerScope, status = status.getOrNull())))
            }
        }

        post("/batch/{batchId}/claim") {
            val batchId = call.parameters["batchId"]!!
            val stage = call.resolveRequiredStageParam() ?: return@post
            val buildId = call.request.queryParameters["buildId"]
            val claimed = orchestratorService.claimNextTaskInstance(batchId, stage, buildId, call.callerScope)
            if (claimed == null) {
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(claimed)
            }
        }

        get("/collection/{collectionId}") {
            val collectionId = call.parameters["collectionId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            val page: Result<Page> = call.resolvePageParams()
            if (status.isSuccess && page.isSuccess) {
                call.respondPage(
                    items = runService.getTaskInstancesByCollectionId(collectionId, call.callerScope, status.getOrNull(), page.getOrThrow()),
                    total = runService.countTaskInstancesByCollectionId(collectionId, call.callerScope, status.getOrNull()),
                )
            }
        }

        get("/collection/{collectionId}/summaries") {
            val collectionId = call.parameters["collectionId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            val page: Result<Page> = call.resolvePageParams()
            if (status.isSuccess && page.isSuccess) {
                call.respondPage(
                    items = runService.getTaskSummariesByCollectionId(collectionId, call.callerScope, status.getOrNull(), page.getOrThrow()),
                    total = runService.countTaskInstancesByCollectionId(collectionId, call.callerScope, status.getOrNull()),
                )
            }
        }

        get("/collection/{collectionId}/validation-candidates") {
            val collectionId = call.parameters["collectionId"]!!
            val page: Result<Page> = call.resolvePageParams()
            if (page.isSuccess) {
                call.respondPage(
                    items = runService.getValidationCandidateSummaries(collectionId, call.callerScope, page.getOrThrow()),
                    total = runService.countValidationCandidates(collectionId, call.callerScope),
                )
            }
        }

        get("/collection/{collectionId}/stats") {
            val collectionId = call.parameters["collectionId"]!!
            call.respond(runService.taskInstanceStatsByCollectionId(collectionId, call.callerScope))
        }

        get("/collection/{collectionId}/contains/{instanceId}") {
            val contains = orchestratorService.isTaskInCollection(
                collectionId = call.parameters["collectionId"]!!,
                taskInstanceId = call.parameters["instanceId"]!!,
                scope = call.callerScope,
            )
            call.respond(ContainsResponse(contains))
        }

        get("/collection/{collectionId}/repositories") {
            val collectionId = call.parameters["collectionId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            if (status.isSuccess) {
                call.respond(runService.taskRepositoriesByCollectionId(collectionId, call.callerScope, status.getOrNull()))
            }
        }

        get("/collection/{collectionId}/count") {
            val collectionId = call.parameters["collectionId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            if (status.isSuccess) {
                call.respond(CountResponse(runService.countTaskInstancesByCollectionId(collectionId, call.callerScope, status = status.getOrNull())))
            }
        }

        get("/search-run/{runId}/summaries") {
            val runId = call.parameters["runId"]!!
            val status: Result<TaskStatus?> = call.resolveStatusParam()
            val page: Result<Page> = call.resolvePageParams()
            if (status.isSuccess && page.isSuccess) {
                call.respondPage(
                    items = runService.getTaskSummariesBySearchRunId(runId, call.callerScope, status.getOrNull(), page.getOrThrow()),
                    total = runService.countTaskInstancesBySearchRunId(runId, call.callerScope, status.getOrNull()),
                )
            }
        }

        get("/search-run/{runId}/stats") {
            val runId = call.parameters["runId"]!!
            call.respond(runService.taskInstanceStatsBySearchRunId(runId, call.callerScope))
        }

        get("/{id}") {
            val id = call.parameters["id"]!!
            val task = runService.getTaskInstance(id, call.callerScope)
            if (task == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Task instance not found"))
            } else {
                call.respond(task)
            }
        }
    }
}

private fun Route.configureExecutionValidationMemoryRoutes(orchestratorService: OrchestratorService) {
    route("/execution-validation-memory") {
        route("/setup-commands") {
            get("/{owner}/{repo}") {
                val owner = call.parameters["owner"]!!
                val repo = call.parameters["repo"]!!
                when (val result = orchestratorService.getProjectSetupCommands(owner, repo)) {
                    is ServiceResult.Success -> call.respond(result.value)
                    is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                }
            }

            serviceOnly {
                put {
                    val commands = call.receive<ProjectSetupCommands>()
                    when (val result = orchestratorService.saveProjectSetupCommands(commands)) {
                        is ServiceResult.Success -> call.respond(HttpStatusCode.OK, StatusResponse("ok"))
                        is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
                    }
                }
            }
        }

        get("/{taskInstanceId}/{validationStrategy}") {
            val taskInstanceId = call.parameters["taskInstanceId"]!!
            val strategyName = call.parameters["validationStrategy"]!!
            val validationStrategy = ValidationStrategy.entries.firstOrNull { it.name.equals(strategyName, ignoreCase = true) }
                ?: return@get call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("Unknown validation strategy '$strategyName'; one of ${ValidationStrategy.entries.joinToString()}"),
                )
            when (val result = orchestratorService.getValidatedTask(taskInstanceId, validationStrategy)) {
                // As the sealed type, so the body keeps the "type" discriminator every reader expects.
                is ServiceResult.Success -> call.respond<ExecutionValidationMemoryStatus>(result.value)
                is ServiceResult.Error -> call.respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
            }
        }
    }
}

private class AccessGuardSelector(private val guardName: String) : RouteSelector() {
    // Transparent: matches without consuming a path segment, invisible to URL resolution.
    override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int) =
        RouteSelectorEvaluation.Transparent

    override fun toString() = "($guardName)"
}

/**
 * Routes in [build] answer 403 to service accounts. Handlers inside may read [callerUser].
 */
internal fun Route.userOnly(build: Route.() -> Unit): Route {
    // All routes are RoutingNodes; the raw pipeline API (intercept/finish) lives on the node.
    val guarded = createChild(AccessGuardSelector("userOnly")) as RoutingNode
    guarded.intercept(ApplicationCallPipeline.Plugins) {
        // The interceptor's receiver is the raw pipeline context; `context` is the call.
        if (context.callerIdentity !is CallerIdentity.User) {
            context.respond(HttpStatusCode.Forbidden, ErrorResponse("Service accounts cannot access this endpoint"))
            finish()
        }
    }
    guarded.build()
    return guarded
}

/**
 * Routes in [build] answer 403 unless the caller is a service account. When [serviceName] is set,
 * only that specific service is allowed. Nothing is checked while auth is disabled.
 */
internal fun Route.serviceOnly(serviceName: String? = null, build: Route.() -> Unit): Route {
    val guarded = createChild(AccessGuardSelector("serviceOnly")) as RoutingNode
    guarded.intercept(ApplicationCallPipeline.Plugins) {
        // With AUTH_ENABLED=false every caller is the dev user, the workers included, so none would pass.
        if (context.callerContext.authDisabled) return@intercept
        val caller = context.callerIdentity
        if (caller !is CallerIdentity.Service || serviceName != null && caller.name != serviceName) {
            val error = serviceName?.let { "Only the '$it' service may access this endpoint" }
                ?: "Only service accounts may access this endpoint"
            context.respond(HttpStatusCode.Forbidden, ErrorResponse(error))
            finish()
        }
    }
    guarded.build()
    return guarded
}

/** X-Total-Count so a caller can tell a full page from the end of the collection. */
private suspend inline fun <reified T : Any> ApplicationCall.respondPage(items: List<T>, total: Long) {
    response.headers.append(TOTAL_COUNT_HEADER, total.toString())
    respond(items)
}

private suspend fun ApplicationCall.resolvePageParams(): Result<Page> {
    val limit = request.queryParameters["limit"]
    val offset = request.queryParameters["offset"]
    val parsedLimit = limit?.toIntOrNull()
    val parsedOffset = offset?.toIntOrNull()
    if ((limit != null && parsedLimit == null) || (offset != null && (parsedOffset == null || parsedOffset < 0))) {
        respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("limit and offset must be non-negative integers (limit is capped at ${Page.MAX_LIMIT})"),
        )
        return Result.failure(IllegalArgumentException("bad paging parameters"))
    }
    return Result.success(Page.of(parsedLimit, parsedOffset))
}

/** Responds with the error itself when the caller cannot see the `{collectionId}` collection. */
private suspend fun ApplicationCall.resolveCollection(orchestratorService: OrchestratorService): Collection? {
    val collectionId = parameters["collectionId"]!!
    return when (val result = orchestratorService.getCollectionById(collectionId, callerScope)) {
        is ServiceResult.Success -> result.value
        is ServiceResult.Error -> {
            respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
            null
        }
    }
}

private suspend fun ApplicationCall.respondJsonDataset(runService: PipelineRunService, collection: Collection, status: TaskStatus?) {
    val export = JsonDatasetExport.forCollection(runService, collection.id, callerScope, status)
    respondAsAttachment("${collection.tag}.json")
    respondTextWriter(ContentType.Application.Json) { export.writeTo(this) }
}

// The tasks that cannot be converted are left out without a word in the response: a download is a
// 200 or no file at all. Callers learn which ones from harbor-check, as the UI does before downloading.
private suspend fun ApplicationCall.respondHarborDataset(runService: PipelineRunService, collection: Collection, status: TaskStatus?) {
    if (status != null && status != TaskStatus.SUCCESS) {
        respond(HttpStatusCode.BadRequest, ErrorResponse("A Harbor dataset holds accepted tasks only; status can only be ${TaskStatus.SUCCESS}"))
        return
    }
    val export = HarborDatasetExport.forCollection(runService, collection.id, callerScope)
    respondAsAttachment("${collection.tag}-harbor.zip")
    respondOutputStream(ContentType.Application.Zip) {
        export.writeZipTo(this, HarborDatasetExport.rootDirectoryName(collection.tag))
    }
}

private fun ApplicationCall.respondAsAttachment(fileName: String) {
    response.header(
        HttpHeaders.ContentDisposition,
        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, fileName).toString(),
    )
}

private suspend fun ApplicationCall.resolveDatasetFormatParam(): Result<DatasetType> {
    val formatParam = request.queryParameters["format"] ?: return Result.success(DatasetType.JSON)
    return try {
        Result.success(DatasetType.valueOf(formatParam.uppercase()))
    } catch (e: IllegalArgumentException) {
        respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("Unknown format '$formatParam'. Available formats: ${DatasetType.entries.joinToString { it.name.lowercase() }}")
        )
        Result.failure(e)
    }
}

private suspend fun ApplicationCall.resolveStatusParam(): Result<TaskStatus?> {
    val statusParam = request.queryParameters["status"] ?: return Result.success(null)
    return try {
        Result.success(TaskStatus.valueOf(statusParam.uppercase()))
    } catch (e: IllegalArgumentException) {
        respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("Unknown status '$statusParam'. Available statuses: ${TaskStatus.entries.joinToString()}")
        )
        Result.failure(e)
    }
}

private suspend fun ApplicationCall.resolveStageParam(): Result<ValidationStage?> {
    val stageParam = request.queryParameters["stage"] ?: return Result.success(null)
    return try {
        Result.success(ValidationStage.valueOf(stageParam.uppercase()))
    } catch (e: IllegalArgumentException) {
        respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("Unknown stage '$stageParam'. Available stages: ${ValidationStage.entries.joinToString()}")
        )
        Result.failure(e)
    }
}

/**
 * The `?stage=` a claim needs: a claim with no stage would pick a task for whichever stage its saved results lead to,
 * which the worker can't process. Responds 400 and returns null when the stage is missing or unknown.
 */
private suspend fun ApplicationCall.resolveRequiredStageParam(): ValidationStage? {
    val stage = resolveStageParam().getOrElse { return null }
    if (stage == null) {
        respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("Missing stage. Available stages: ${ValidationStage.entries.joinToString()}")
        )
    }
    return stage
}

private const val TOTAL_COUNT_HEADER = "X-Total-Count"

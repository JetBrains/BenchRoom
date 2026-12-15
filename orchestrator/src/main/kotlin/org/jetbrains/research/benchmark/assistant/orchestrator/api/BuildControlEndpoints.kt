package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TEAMCITY_WEBHOOK_SERVICE
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.callerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.callerUser
import org.jetbrains.research.benchmark.assistant.orchestrator.model.request.BuildControlRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.ErrorResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.LaunchedBuildsResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.StatusResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.StoppedBuildsResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.service.BuildControlService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ServiceResult
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityWebhookEvent

/**
 * Routes that act on TeamCity builds.
 *
 * - POST `/api/webhooks/teamcity` - TeamCity webhook receiver (BUILD_STARTED, BUILD_FINISHED,
 *   BUILD_INTERRUPTED, ...), for the `teamcity-webhook` service only
 * - POST `/api/builds/{id}/stop` - Stop one build; the tasks it held go back to PENDING
 * - POST `/api/builds/{id}/restart` - Start a new build for the same run and batch as an ended one
 * - POST `/api/runs/{id}/stop` - Stop every build of the run that is still queued or running
 * - POST `/api/runs/{id}/resume` - Restart each stopped or failed batch that has PENDING tasks left
 * - POST `/api/collections/{collectionId}/pause` - Stop every active build of every run in the dataset
 * - POST `/api/collections/{collectionId}/resume` - Resume every run of the dataset
 *
 * Restart and resume take a [BuildControlRequest] body with the caller's credentials; `{}` uses the
 * environment's defaults.
 */
fun Application.configureBuildControlEndpoints(buildControl: BuildControlService) {
    routing {
        route("/api") {
            serviceOnly(TEAMCITY_WEBHOOK_SERVICE) {
                configureTeamCityWebhook(buildControl)
            }
            userOnly {
                configureBuildRoutes(buildControl)
                configureRunControlRoutes(buildControl)
                configureCollectionControlRoutes(buildControl)
            }
        }
    }
}

private fun Route.configureTeamCityWebhook(buildControl: BuildControlService) {
    post("/webhooks/teamcity") {
        val event = try {
            TeamCityWebhookEvent.parse(call.receiveText())
        } catch (e: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Not a TeamCity webhook payload: ${e.message}"))
            return@post
        }
        // Always 2xx for a well-formed event, also one this version does not know: anything else
        // would make TeamCity retry it.
        val outcome = buildControl.handleWebhook(event, call.callerScope)
        call.respond(StatusResponse(outcome.name.lowercase()))
    }
}

private fun Route.configureBuildRoutes(buildControl: BuildControlService) {
    route("/builds/{id}") {
        post("/stop") {
            val result = buildControl.stopBuild(call.parameters["id"]!!, call.callerScope, call.callerUser.email)
            call.respondResult(result) { StatusResponse("stopped") }
        }

        post("/restart") {
            val request = call.receive<BuildControlRequest>()
            val result = buildControl.restartBuild(call.parameters["id"]!!, call.callerScope, request.envParameters)
            call.respondResult(result, HttpStatusCode.Created) { LaunchedBuildsResponse(listOf(it.id)) }
        }
    }
}

private fun Route.configureRunControlRoutes(buildControl: BuildControlService) {
    route("/runs/{id}") {
        post("/stop") {
            val result = buildControl.stopRun(call.parameters["id"]!!, call.callerScope, call.callerUser.email)
            call.respondResult(result) { StoppedBuildsResponse(it) }
        }

        post("/resume") {
            val request = call.receive<BuildControlRequest>()
            val result = buildControl.resumeRun(
                call.parameters["id"]!!, call.callerUser, call.callerScope, request.envParameters,
            )
            call.respondResult(result, HttpStatusCode.Created) { builds -> LaunchedBuildsResponse(builds.map { it.id }) }
        }
    }
}

private fun Route.configureCollectionControlRoutes(buildControl: BuildControlService) {
    route("/collections/{collectionId}") {
        post("/pause") {
            val result = buildControl.pauseCollection(call.parameters["collectionId"]!!, call.callerScope, call.callerUser.email)
            call.respondResult(result) { StoppedBuildsResponse(it) }
        }

        post("/resume") {
            val request = call.receive<BuildControlRequest>()
            val result = buildControl.resumeCollection(
                call.parameters["collectionId"]!!, call.callerUser, call.callerScope, request.envParameters,
            )
            call.respondResult(result, HttpStatusCode.Created) { builds -> LaunchedBuildsResponse(builds.map { it.id }) }
        }
    }
}


private suspend inline fun <T, reified R : Any> ApplicationCall.respondResult(
    result: ServiceResult<T>,
    successStatus: HttpStatusCode = HttpStatusCode.OK,
    body: (T) -> R,
) {
    when (result) {
        is ServiceResult.Success -> respond(successStatus, body(result.value))
        is ServiceResult.Error -> respond(result.kind.toHttpStatusCode(), ErrorResponse(result.message))
    }
}

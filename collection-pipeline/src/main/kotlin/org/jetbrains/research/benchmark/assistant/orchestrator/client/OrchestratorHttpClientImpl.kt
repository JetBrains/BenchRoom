package org.jetbrains.research.benchmark.assistant.orchestrator.client

import org.jetbrains.research.benchmark.assistant.common.model.request.SaveStageResultsRequest
import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.DEFAULT
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.reflect.typeInfo
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.reflect.typeOf
import java.net.URLEncoder
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.*
import org.jetbrains.research.benchmark.assistant.common.util.BASIC_AUTH_HEADER
import org.jetbrains.research.benchmark.assistant.common.util.basicAuthHeaderValue
import org.jetbrains.research.benchmark.assistant.common.util.getTeamCityServiceCredentials
import org.jetbrains.research.benchmark.assistant.util.getOrchestratorServiceBaseUrl
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunConfig
import org.jetbrains.research.benchmark.assistant.common.model.request.*

class OrchestratorHttpClientImpl(
    private val baseUrl: String,
    serviceCredentials: Pair<String, String>? = null,
    /** One entry per retry, so the default makes three attempts in total. */
    private val writeRetryDelays: List<Duration> = listOf(1.seconds, 2.seconds),
    /**
     * The TeamCity build this worker runs in. When claiming a task, we also send the current build's id.
     * If this build is considered inactive by the orchestrator, the claim will be rejected.
     * If the build id is not provided in the current environment, we skip the build id check.
     * This additional check is needed to prevent situations when a dying build claims a task
     * after BenchRoom recorded the stop, because it would get stuck in running indefinitely.
     */
    private val teamCityBuildId: String? = null,
) : OrchestratorHttpClient {
    private val logger = LoggerFactory.create(requireNotNull(OrchestratorHttpClientImpl::class.qualifiedName))

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                isLenient = true
            })
        }
        install(Logging) {
            logger = Logger.DEFAULT
            level = LogLevel.ALL // log both response body and headers
            // The log goes into the build's artifacts, readable by anyone who can open the build.
            sanitizeHeader { it == HttpHeaders.Authorization || it == BASIC_AUTH_HEADER }
        }
        if (serviceCredentials != null) {
            val (username, password) = serviceCredentials
            install(DefaultRequest) {
                // Authorization gets the request past a reverse proxy's basic-auth check but may be
                // stripped there; BASIC_AUTH_HEADER carries the same value to the backend.
                header(HttpHeaders.Authorization, basicAuthHeaderValue(username, password))
                header(BASIC_AUTH_HEADER, basicAuthHeaderValue(username, password))
            }
        }
    }

    override suspend fun getConfig(pipelineRunId: String): RunConfig? =
        getJson<RunConfig>("/api/runs/$pipelineRunId/config").bodyOrNull()

    override suspend fun getPipelineRun(id: String): PipelineRunSummary? =
        getJson<PipelineRunSummary>("/api/runs/$id").bodyOrNull()

    override suspend fun countTaskInstancesByBatchId(batchId: String, status: TaskStatus): Long =
        count("/api/task-instances/batch/$batchId/count?status=${status.name}")

    override suspend fun countTaskInstancesByCollectionId(collectionId: String, status: TaskStatus): Long =
        count("/api/task-instances/collection/$collectionId/count?status=${status.name}")

    private suspend fun count(path: String): Long =
        when (val result = getJson<Map<String, Long>>(path)) {
            is HttpResult.Success -> result.body["count"]
                ?: throw IOException("Count response has no 'count': GET $path -> ${result.body}")

            else -> throw IOException("Could not count task instances: GET $path -> $result")
        }

    override suspend fun isTaskInCollection(collectionId: String, taskInstanceId: String): Boolean {
        val path = "/api/task-instances/collection/$collectionId/contains/$taskInstanceId"
        return when (val result = getJson<Map<String, Boolean>>(path)) {
            is HttpResult.Success -> result.body["contains"]
                ?: throw IOException("Membership response has no 'contains': GET $path -> ${result.body}")
            else -> throw IOException("Could not check dataset membership: GET $path -> $result")
        }
    }

    override suspend fun uploadTaskInstances(collectionId: String, searchRunId: String, items: List<TaskInstance>) = sendWrite {
        postJson<Unit>("/api/task-instances", UploadTaskInstancesRequest(collectionId, items, searchRunId))
    }

    override suspend fun saveStageResults(collectionId: String, item: TaskInstance, batchId: String) = sendWrite {
        putJson("/api/task-instances/${item.instanceId}/stage-results", SaveStageResultsRequest(collectionId, batchId, item))
    }

    override suspend fun updateTaskInstanceStatus(
        collectionId: String,
        taskInstanceId: String,
        batchId: String,
        newStatus: TaskStatus,
        newAttemptNumber: Int?,
    ) = sendWrite {
        putJson(
            "/api/task-instances/$taskInstanceId/status",
            UpdateTaskInstanceStatusRequest(collectionId, batchId, newStatus, newAttemptNumber),
        )
    }

    override suspend fun recordValidationOutcome(
        collectionId: String,
        outcome: ExecutionValidationMemoryStatus,
        task: TaskInstance,
        batchId: String,
    ) = sendWrite {
        putJson(
            "/api/task-instances/${outcome.taskInstanceId}/outcome",
            RecordValidationOutcomeRequest(collectionId, batchId, outcome, task),
        )
    }

    override suspend fun claimNextTaskInstance(batchId: String, stage: ValidationStage): ClaimResult =
        claimNext("/api/task-instances/batch/$batchId/claim" + claimQuery(stage))

    private fun claimQuery(stage: ValidationStage): String =
        "?stage=${stage.name}" + teamCityBuildId?.let { "&buildId=" + URLEncoder.encode(it, Charsets.UTF_8) }.orEmpty()

    override suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>? =
        getJson<ProjectSetupCommands>("/api/execution-validation-memory/setup-commands/$owner/$repo")
            .bodyOrNull()?.commands

    override suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands): Boolean =
        trySendWrite {
            putJson("/api/execution-validation-memory/setup-commands", commands)
        }

    override suspend fun updateBuildStatus(
        buildId: String,
        status: BuildState,
        errorMessage: String?,
    ): Boolean = trySendWrite {
        putJson("/api/builds/$buildId/status", UpdateBuildStatusRequest(status, errorMessage))
    }

    /**
     * Retries connection failures, 5xx and 429 with [writeRetryDelays] between attempts, and throws
     * [IOException] once they run out or the orchestrator rejects the request outright.
     * Claims never go through here: a retried claim whose first response was lost would leave
     * the first task RUNNING with no worker.
     */
    private suspend fun sendWrite(send: suspend () -> HttpResult<*>) {
        var attempt = 1
        while (true) {
            val failure = attemptWrite(send) ?: return
            val retryDelay = writeRetryDelays.getOrNull(attempt - 1)
            if (!failure.retryable || retryDelay == null) {
                if (failure.removed) throw TaskRemovedException("Task was removed from its collection: ${failure.message}")
                throw IOException("Write failed after $attempt attempt(s): ${failure.message}", failure.cause)
            }
            logger.warning { "Write failed on attempt $attempt, retrying in $retryDelay: ${failure.message}" }
            delay(retryDelay)
            attempt++
        }
    }

    /** For writes the pipeline can do without: a failure is logged and reported as `false`. */
    private suspend fun trySendWrite(send: suspend () -> HttpResult<*>): Boolean =
        try {
            sendWrite(send)
            true
        } catch (e: IOException) {
            logger.warning { e.message ?: "Write failed" }
            false
        }

    private suspend fun attemptWrite(send: suspend () -> HttpResult<*>): WriteFailure? {
        val result = try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return WriteFailure(e.toString(), retryable = true, cause = e)
        }
        return when (result) {
            is HttpResult.Success, HttpResult.NoContent -> null
            HttpResult.NotFound -> WriteFailure("404 Not Found", retryable = false)
            is HttpResult.Error -> WriteFailure(
                message = "${result.status}; body=${result.body}",
                retryable = result.status.value >= 500 || result.status == HttpStatusCode.TooManyRequests,
                removed = result.status == HttpStatusCode.Gone,
            )
        }
    }

    private class WriteFailure(
        val message: String,
        val retryable: Boolean,
        val cause: Throwable? = null,
        val removed: Boolean = false,
    )

    private suspend fun claimNext(path: String): ClaimResult {
        val result = try {
            postJson<TaskInstance>(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = "Claim request threw: POST $path -> ${e.message}"
            logger.warning { message }
            return ClaimResult.TransientError(message = message, cause = e)
        }
        return when (result) {
            is HttpResult.Success -> ClaimResult.Claimed(result.body)
            HttpResult.NoContent -> ClaimResult.NoPendingTasks
            HttpResult.NotFound -> {
                val message = "Claim endpoint returned 404 (unexpected for an active worker): POST $path"
                logger.warning { message }
                ClaimResult.TransientError(message = message)
            }

            is HttpResult.Error -> {
                val message = "Claim request failed: POST $path -> ${result.status}; body=${result.body}"
                logger.warning { message }
                ClaimResult.TransientError(message = message)
            }
        }
    }

    private suspend inline fun <reified T> getJson(path: String): HttpResult<T> {
        val response = httpClient.get("$baseUrl$path")
        return if (response.status.isSuccess()) HttpResult.Success(response.body<T>())
        else nonSuccessResult(response)
    }

    private suspend inline fun <reified T> postJson(path: String, body: Any? = null): HttpResult<T> {
        val response = httpClient.post("$baseUrl$path") {
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        return when {
            response.status == HttpStatusCode.NoContent -> HttpResult.NoContent
            response.status.isSuccess() -> {
                @Suppress("UNCHECKED_CAST")
                val parsed: T = if (typeOf<T>() == typeOf<Unit>()) Unit as T else response.body<T>()
                HttpResult.Success(parsed)
            }

            else -> nonSuccessResult(response)
        }
    }

    private suspend inline fun <reified T> putJson(path: String, body: T): HttpResult<Unit> {
        val response = httpClient.put("$baseUrl$path") {
            contentType(ContentType.Application.Json)
            setBody(body, typeInfo<T>())
        }
        return if (response.status.isSuccess()) HttpResult.Success(Unit)
        else nonSuccessResult(response)
    }

    private suspend fun nonSuccessResult(response: HttpResponse): HttpResult<Nothing> =
        when (response.status) {
            HttpStatusCode.NotFound -> HttpResult.NotFound
            else -> HttpResult.Error(response.status, runCatching { response.bodyAsText() }.getOrNull())
        }

    companion object {
        fun fromEnvironment(): OrchestratorHttpClientImpl = OrchestratorHttpClientImpl(
            baseUrl = getOrchestratorServiceBaseUrl(),
            serviceCredentials = getTeamCityServiceCredentials(),
            // Declared on the TeamCity build configuration as env.TEAMCITY_BUILD_ID = %teamcity.build.id%.
            teamCityBuildId = System.getenv("TEAMCITY_BUILD_ID")?.takeIf(String::isNotBlank),
        )
    }
}

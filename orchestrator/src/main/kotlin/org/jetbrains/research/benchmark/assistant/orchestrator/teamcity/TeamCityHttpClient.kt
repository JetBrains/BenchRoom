package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.slf4j.LoggerFactory

/**
 * HTTP-based TeamCity client using TeamCity REST API.
 *
 * Assumes:
 * - TeamCity URL and auth token are provided via config/env vars
 * - Uses bearer token authentication
 * - REST API format: JSON (Accept/Content-Type headers)
 */
class TeamCityHttpClient(
    baseUrl: String,
    private val authToken: SecretToken,
    override val orchestratorBaseUrl: String,
    override val serviceCredentials: BasicAuthCredentials.ServiceCredentials? = null,
    // Branch the triggered builds should run the pipeline code from (logical branch name per
    // the build config's branch specification). Null = the build config's default branch.
    private val buildBranch: String? = null,
    override val buildConfigId: String,
) : TeamCityClient {

    private val baseUrl = baseUrl.trimEnd('/')

    private val httpClientLogger = LoggerFactory.getLogger(TeamCityHttpClient::class.java)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = false
    }

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(json)
        }
        install(DefaultRequest) {
            header(HttpHeaders.Authorization, "Bearer ${authToken.reveal()}")
            accept(ContentType.Application.Json)
        }
    }

    override suspend fun triggerBuild(buildConfigId: String, parameters: List<TeamCityBuildParameter>): String {
        val url = "$baseUrl/app/rest/buildQueue"
        // Log via params' toString(), which masks secrets — never enable Ktor wire logging (raw body leaks tokens).
        httpClientLogger.info(
            "TeamCity request: POST $url, configId=$buildConfigId, branch=${buildBranch ?: "<default>"}, params=$parameters"
        )

        val payload = TriggerBuildRequest(
            buildType = BuildTypeRef(id = buildConfigId),
            properties = PropertyList(parameters),
            branchName = buildBranch,
        )

        val response = httpClient.post(url) {
            contentType(ContentType.Application.Json)
            setBody(payload)
        }

        val buildResponse = response.body<TriggerBuildResponse>()
        httpClientLogger.info("TeamCity response: status=${response.status}, buildId=${buildResponse.id}")
        return buildResponse.id.toString()
    }

    // A queued build is only addressable through the queue and a started one only through builds, and
    // the caller's view of which it is may be stale by now — so ask the queue first and fall through.
    override suspend fun cancelBuild(buildId: String, comment: String) {
        val request = BuildCancelRequest(comment = comment, readdIntoQueue = false)
        val fromQueue = postCancel("$baseUrl/app/rest/buildQueue/id:$buildId", request)
        if (fromQueue.isSuccess()) return
        val running = postCancel("$baseUrl/app/rest/builds/id:$buildId", request)
        check(running.isSuccess()) { "TeamCity refused to cancel build $buildId: HTTP ${running.value}" }
    }

    private suspend fun postCancel(url: String, request: BuildCancelRequest): HttpStatusCode {
        val response = httpClient.post(url) {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        httpClientLogger.info("TeamCity request: POST $url (cancel) -> ${response.status}")
        return response.status
    }

    override suspend fun fetchBuild(buildId: String): TeamCityBuild? {
        val response = httpClient.get("$baseUrl/app/rest/builds/id:$buildId") {
            parameter("fields", "id,buildTypeId,state,status,statusText,canceledInfo(text,user(username,name))")
        }
        if (response.status == HttpStatusCode.NotFound) return null
        check(response.status.isSuccess()) { "TeamCity answered HTTP ${response.status.value} for build $buildId" }
        return response.body<TeamCityBuild>()
    }
}

@Serializable
private data class BuildCancelRequest(val comment: String, val readdIntoQueue: Boolean)

@Serializable
private data class TriggerBuildRequest(
    val buildType: BuildTypeRef,
    val properties: PropertyList? = null,
    val branchName: String? = null, // omitted from the JSON when null (encodeDefaults=false), so TC falls back to the default branch.
)

@Serializable
private data class BuildTypeRef(val id: String)

@Serializable
private data class PropertyList(val property: List<TeamCityBuildParameter>)

@Serializable
data class TeamCityBuildParameter(
    val name: String,
    val value: String,
) {
    override fun toString(): String {
        val sensitiveKeys = listOf("token", "password", "secret", "key")
        val isSensitive = sensitiveKeys.any { name.contains(it, ignoreCase = true) }
        val maskedValue = if (isSensitive) "****" else value
        return "${this::class.simpleName}(name=$name, value=$maskedValue)"
    }
}

@Serializable
private data class TriggerBuildResponse(
    val id: Long,
    val buildTypeId: String? = null,
    val state: String? = null,
)

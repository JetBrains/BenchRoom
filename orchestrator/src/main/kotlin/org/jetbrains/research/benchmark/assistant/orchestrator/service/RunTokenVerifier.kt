package org.jetbrains.research.benchmark.assistant.orchestrator.service

import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException

/** A token a run authenticates with, carrying what a check of it needs beyond the token itself. */
sealed interface RunToken {
    val displayName: String

    data object Llm : RunToken {
        override val displayName = "LiteLLM token"
    }

    data object GitHub : RunToken {
        override val displayName = "GitHub token"
    }

    data class YouTrack(val instanceUrl: String) : RunToken {
        override val displayName = "YouTrack token"
    }

    data class Jira(val instanceUrl: String) : RunToken {
        override val displayName = "Jira token"
    }
}

/**
 * Checks that a token a run will authenticate with is still accepted, before any build is triggered. A build with an
 * expired token otherwise queues, clones and sets up for minutes only to fail on its first request.
 */
fun interface RunTokenVerifier {
    /** Null when the token works, else what came back instead: the status the service answered, or why no answer came. */
    suspend fun verify(token: RunToken, envParameters: RunEnvParameters): String?

    companion object {
        val ACCEPT_ALL = RunTokenVerifier { _, _ -> null }
    }
}

data class FailedTokenCheck(val token: RunToken, val detail: String)

/** Side by side, so starting a run waits for one round trip however many tokens it needs. */
suspend fun RunTokenVerifier.failedChecks(tokens: List<RunToken>, envParameters: RunEnvParameters): List<FailedTokenCheck> =
    coroutineScope {
        tokens.map { token -> async { verify(token, envParameters)?.let { FailedTokenCheck(token, it) } } }
            .awaitAll()
            .filterNotNull()
    }

/** One wording for a rejected token and a server that did not answer alike: the detail in parentheses tells which. */
fun tokenCheckFailedMessage(failed: List<FailedTokenCheck>): String {
    val tokens = failed.map { "the ${it.token.displayName} (${it.detail})" }
    val them = if (failed.size == 1) "it" else "them"
    return "Couldn't verify ${tokens.inWords()}. Check $them in Settings or try again later."
}

private fun List<String>.inWords(): String =
    if (size <= 1) joinToString("") else dropLast(1).joinToString(", ") + " and " + last()

/**
 * Makes one cheap, side-effect-free authenticated request per check: listing models on the configured LLM endpoint and
 * asking GitHub, YouTrack and Jira who the token belongs to.
 * None of them consumes quota; GitHub's rate-limit endpoint does not even count against the rate limit. Any error
 * answer, and any failure to get an answer at all, fails the check, since the build would hit the same wall.
 */
class HttpRunTokenVerifier(
    private val httpClient: HttpClient = defaultHttpClient(),
) : RunTokenVerifier {

    private val logger = LoggerFactory.getLogger(HttpRunTokenVerifier::class.java)

    override suspend fun verify(token: RunToken, envParameters: RunEnvParameters): String? {
        if (token == RunToken.Llm && envParameters.litellmBaseUrl.isBlank()) return "LiteLLM base URL is required"
        if (token is RunToken.YouTrack && token.instanceUrl.isBlank()) return "YouTrack instance URL is required"
        try {
            request(token, envParameters)
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val status = httpStatusOf(e)
            if (status == null) {
                logger.warn("Check of the ${token.displayName} could not reach the server", e)
                return "no answer from the server: ${e.message ?: e::class.simpleName}"
            }
            logger.info("Check of the ${token.displayName} failed: HTTP $status")
            return "HTTP $status"
        }
    }

    private suspend fun request(token: RunToken, envParameters: RunEnvParameters) = when (token) {
        RunToken.Llm -> requestLitellm(envParameters)
        RunToken.GitHub -> requestAuthenticated(GITHUB_RATE_LIMIT_URL, envParameters.githubToken)
        is RunToken.YouTrack -> requestAuthenticated(youtrackCurrentUserUrl(token.instanceUrl), envParameters.youtrackToken)
        is RunToken.Jira -> requestAuthenticated(jiraCurrentUserUrl(token.instanceUrl), envParameters.jiraToken)
    }

    private suspend fun requestLitellm(envParameters: RunEnvParameters) {
        val baseUrl = envParameters.litellmBaseUrl.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("LiteLLM base URL is required")
        OpenAILLMClient(
            apiKey = envParameters.litellmToken.reveal(),
            settings = OpenAIClientSettings(baseUrl = baseUrl),
            baseClient = httpClient,
        ).use { it.models() }
    }

    // The pipeline sends every one of these tokens as a bearer token too.
    private suspend fun requestAuthenticated(url: String, token: SecretToken) {
        httpClient.get(url) {
            expectSuccess = true
            bearerAuth(token.reveal())
            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
        }
    }

    companion object {
        private const val GITHUB_RATE_LIMIT_URL = "https://api.github.com/rate_limit"
        private const val TIMEOUT_MILLIS = 15_000L

        private fun youtrackCurrentUserUrl(instanceUrl: String): String {
            require(instanceUrl.isNotBlank()) { "YouTrack instance URL is required" }
            return "${instanceUrl.trimEnd('/')}/api/users/me?fields=id"
        }
        private fun jiraCurrentUserUrl(instanceUrl: String) = "${instanceUrl.trimEnd('/')}/rest/api/2/myself"

        private fun httpStatusOf(e: Exception): Int? = when (e) {
            is KoogHttpClientException -> e.statusCode
            is ResponseException -> e.response.status.value
            else -> null
        }

        // Built on an engine instance, not the CIO factory, so the client does not manage the engine:
        // closing the config() copy each OpenAILLMClient makes then leaves the shared engine and its
        // connections alone, and it is never closed, as the verifier lives as long as the orchestrator.
        private fun defaultHttpClient() = HttpClient(CIO.create()) {
            install(HttpTimeout) {
                requestTimeoutMillis = TIMEOUT_MILLIS
                connectTimeoutMillis = TIMEOUT_MILLIS
            }
        }
    }
}

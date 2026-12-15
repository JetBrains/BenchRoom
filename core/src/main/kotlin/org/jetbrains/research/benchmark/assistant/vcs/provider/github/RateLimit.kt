package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.serialization.kotlinx.json.json
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.util.getGitHubToken
import kotlin.text.Regex
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.RateLimitExceededException
import org.jetbrains.research.benchmark.assistant.vcs.performHttpRequestWithRetry
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubGraphQlRateLimitErrorResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubRateLimitResponse

internal suspend fun HttpResponse.checkRateLimits() {
    val isCoreRateLimit = status.value == 403 && bodyAsText().contains("rate limit")
    val isGraphQlRateLimit = status.value == 200 &&
            runCatching { Json.decodeFromString<GitHubGraphQlRateLimitErrorResponse>(bodyAsText()) }
                .getOrNull()?.errors?.firstOrNull { it.type == "RATE_LIMIT" } != null
    val isHtmlRateLimit = status.value == 429 && status.description.contains("Too Many Requests")

    if (isHtmlRateLimit) {
        val retryAt = Clock.System.now() + parseHTMLRetryAfterHeader(this)
        throw RateLimitExceededException(retryAt)
    }

    // The Github /rate-limit API itself is not always reliable. When running into a rate limit for diff fetching,
    // we have used up the core rate limit. However, the rate limit api says 0 used core tokens...
    // Instead, we can use the headers from the initial request that gave a rate limit response to determine the retry
    // time.
    if (isCoreRateLimit) {
        val retryAtFromHeaders = headers.extractResetTime()
        val retryAtFromAPI = getResetTimeViaAPI()
        val retryAt = maxOf(retryAtFromHeaders, retryAtFromAPI)
        throw RateLimitExceededException(retryAt)
    }

    if (isGraphQlRateLimit) {
        val retryAt = getResetTimeViaAPI()
        throw RateLimitExceededException(retryAt)
    }
}

private suspend fun parseHTMLRetryAfterHeader(response: HttpResponse): Duration {
    val retryAfterSeconds = Regex("""Retry-After=\[(\d+)\]""")
        .find(response.bodyAsText())
        ?.groupValues?.get(1)
        ?.toLongOrNull() ?: 60
    return retryAfterSeconds.seconds
}

private fun Headers.extractResetTime(): Instant {
    val resetInstant = Instant.fromEpochSeconds(this.getAll("x-ratelimit-reset")?.firstOrNull()?.toLongOrNull() ?: 0)
    return resetInstant
}

private suspend fun getResetTimeViaAPI(): Instant {
    val rateLimitStatus = getRateLimitStatus()
    return rateLimitStatus.resources.getRetryTime()
}

internal suspend fun getRateLimitStatus(): GitHubRateLimitResponse {
    val client = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
            })
        }
    }
    return client.use {
        val response = performHttpRequestWithRetry(
            requestType = client::get,
            url = "https://api.github.com/rate_limit",
            acceptHeader = "application/vnd.github+json",
            authRequired = true,
            token = getGitHubToken()
        )


        val json = Json { ignoreUnknownKeys = true }
        json.decodeFromString<GitHubRateLimitResponse>(response.bodyAsText())
    }
}

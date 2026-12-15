package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubGraphQlErrorResponse

private val lenientJson = Json { ignoreUnknownKeys = true }

/**
 * GitHub reports GraphQL failures such as FORBIDDEN with a 200 status and an `errors` field next to `data`.
 * The typed responses don't declare `errors`, so without this check the real cause is lost in a serialization error.
 * Must run after [checkRateLimits] and [checkInvalidCursor], which handle their error types specially.
 */
internal suspend fun HttpResponse.checkGraphQlErrors() {
    val errors = runCatching { lenientJson.decodeFromString<GitHubGraphQlErrorResponse>(bodyAsText()) }
        .getOrNull()?.errors.orEmpty()

    if (errors.isNotEmpty()) {
        val details = errors.joinToString("; ") { "${it.type}: ${it.message}" }
        error("GitHub GraphQL request failed: $details")
    }
}

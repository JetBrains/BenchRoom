package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.tools.search.common.InvalidCursorException
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubGraphQlErrorResponse

private val lenientJson = Json { ignoreUnknownKeys = true }

internal suspend fun HttpResponse.checkInvalidCursor() {
    val isInvalidCursor = status.value == 200 &&
            runCatching { lenientJson.decodeFromString<GitHubGraphQlErrorResponse>(bodyAsText()) }
                .getOrNull()?.errors?.any { it.type == "INVALID_CURSOR_ARGUMENTS" } == true

    if (isInvalidCursor) {
        throw InvalidCursorException("GraphQL returned INVALID_CURSOR_ARGUMENTS. The cursor may have expired.")
    }
}

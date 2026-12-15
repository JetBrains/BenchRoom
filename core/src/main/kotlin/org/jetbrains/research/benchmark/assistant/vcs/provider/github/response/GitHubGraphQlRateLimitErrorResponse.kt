package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubGraphQlRateLimitErrorResponse(
    val errors: List<GraphQlRateLimitError>
) {
    @Serializable
    data class GraphQlRateLimitError(
        val type: String,
        val code: String,
        val message: String
    )
}

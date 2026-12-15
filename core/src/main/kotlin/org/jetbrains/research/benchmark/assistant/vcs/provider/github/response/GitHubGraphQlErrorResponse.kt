package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubGraphQlErrorResponse(
    val errors: List<GraphQlError> = emptyList()
) {
    @Serializable
    data class GraphQlError(val type: String = "", val message: String = "")
}

package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubNotFoundErrorResponse(
    val message: String,
    @SerialName("documentation_url")
    val documentationUrl: String,
)

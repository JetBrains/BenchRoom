package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubCompareResponse(
    val status: String,
    @SerialName("ahead_by")
    val aheadBy: Int
)

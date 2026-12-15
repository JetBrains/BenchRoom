package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubRepositoryResponse(val data: Data) {
    @Serializable
    data class Data(val repository: GitHubRepository? = null)
}

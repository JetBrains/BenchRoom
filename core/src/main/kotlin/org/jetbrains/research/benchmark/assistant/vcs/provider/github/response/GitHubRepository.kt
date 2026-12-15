package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.vcs.repository.DefaultBranchRef as DomainDefaultBranchRef
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoVisibility
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository as DomainRepository

/**
 * GraphQL node model returned by GitHub search. Convert it to the domain Repository model
 * via [toDomainRepository] before using elsewhere in the codebase.
 */
@Serializable
internal data class GitHubRepository(
    val name: String,
    val owner: Owner,
    val stargazerCount: Int,
    val visibility: RepoVisibility,
    val isArchived: Boolean,
    val url: String,
    val description: String? = null,
    val defaultBranchRef: DefaultBranchRef,
) {
    @Serializable
    data class DefaultBranchRef(
        val name: String,
        val target: CommitTarget
    )

    @Serializable
    data class CommitTarget(
        val oid: String
    )

    @Serializable
    data class Owner(
        val login: String
    )
}

internal fun GitHubRepository.toDomainRepository(): DomainRepository = DomainRepository(
    name = name,
    owner = owner.login,
    stargazerCount = stargazerCount,
    visibility = visibility,
    isArchived = isArchived,
    url = url,
    description = description,
    defaultBranchRef = DomainDefaultBranchRef(
        head = defaultBranchRef.target.oid,
        ref = defaultBranchRef.name,
    )
)

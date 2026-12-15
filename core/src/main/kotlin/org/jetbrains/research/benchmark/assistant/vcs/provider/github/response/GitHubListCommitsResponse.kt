package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlin.time.Instant
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit as DomainCommit

@Serializable
internal data class GitHubListCommitsResponse(
    val data: Data
) {

    @Serializable
    data class Data(
        val repository: Repository
    )

    @Serializable
    data class Repository(
        val defaultBranchRef: BranchRef? = null,
        val ref: BranchRef? = null
    )

    @Serializable
    data class BranchRef(
        val target: Target
    )

    @Serializable
    data class Target(
        val history: CommitConnection
    )

    @Serializable
    data class CommitConnection(
        val pageInfo: GitHubPageInfo,
        val nodes: List<Commit>
    )

    @Serializable
    data class Commit(
        val oid: String,
        val message: String,
        val committedDate: String,
        val parents: ParentConnection
    ) {
        override fun toString(): String = "Commit OID: $oid"
    }

    @Serializable
    data class ParentConnection(
        val nodes: List<ParentNode>
    )

    @Serializable
    data class ParentNode(
        val oid: String
    )
}

/**
 * Map the GitHub GraphQL commit node to the domain Commit model that is used across the codebase.
 */
internal fun GitHubListCommitsResponse.Commit.toDomainCommit(owner: String, repo: String): DomainCommit =
    DomainCommit(
        repoOwner = owner,
        repoName = repo,
        sha = oid,
        message = message,
        committedDate = Instant.parse(committedDate),
        parentHashes = parents.nodes.map { it.oid }
    )

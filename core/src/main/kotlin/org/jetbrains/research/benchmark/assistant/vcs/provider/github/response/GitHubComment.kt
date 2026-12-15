package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment

@Serializable
internal data class GitHubComment(
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    val body: String,
    val user: User,
    @SerialName("performed_via_github_app")
    val performedViaGitHubApp: AppInfo? = null
) {
    fun toDomainComment() : Comment = Comment(body, Instant.parse(updatedAt))

    @Serializable
    data class User(
        val login: String,
        val type: String
    )

    @Serializable
    data class AppInfo(
        val name: String
    )
}

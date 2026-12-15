package org.jetbrains.research.benchmark.assistant.vcs.repository

import kotlinx.serialization.Serializable

@Serializable
data class Repository(
    // Primary ids for both github and space
    val name: String,
    val owner: String,

    val stargazerCount: Int? = null, // github only
    val visibility: RepoVisibility? = null, // github only

    val isArchived: Boolean,
    val url: String,
    val description: String? = null,
    val defaultBranchRef: DefaultBranchRef,
) {
    val id: String get() = "$owner/$name"

    override fun toString(): String =
        "Repository $id URL: $url" + (description?.let { ", Description: $it" } ?: "")
}

@Serializable
data class DefaultBranchRef(
    val head: String,
    val ref: String,
)

@Serializable
enum class RepoVisibility {
    PUBLIC,
    PRIVATE,
    INTERNAL,
}

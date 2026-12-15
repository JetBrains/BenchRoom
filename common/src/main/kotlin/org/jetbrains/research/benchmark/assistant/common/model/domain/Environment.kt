package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable

@Serializable
data class Environment(
    val dockerFileContent: String,
    val imageUrl: String? = null,
    val postCloneScript: PostCloneScript? = null,
)

@Serializable
data class PostCloneScript(
    val name: String,
    val content: String
)

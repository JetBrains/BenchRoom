package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import kotlinx.serialization.Serializable

@Serializable
data class UpdateCollectionTagRequest(
    val newTag: String
)
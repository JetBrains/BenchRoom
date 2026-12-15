package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import kotlinx.serialization.Serializable

@Serializable
data class CreateCollectionRequest(
    /* The visible dataset's name. Mandatory */
    val tag: String,
)

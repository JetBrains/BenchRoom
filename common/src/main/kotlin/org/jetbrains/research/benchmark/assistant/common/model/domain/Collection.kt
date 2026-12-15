package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class Collection(
    val id: String,
    val tag: String,
    val ownerEmail: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)

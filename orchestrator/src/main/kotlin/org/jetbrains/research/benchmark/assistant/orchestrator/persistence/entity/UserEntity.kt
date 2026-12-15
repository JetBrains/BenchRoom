package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity

import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import kotlin.time.Instant

data class UserEntity(
    val id: String,
    val email: String,
    val role: UserRole,
    val createdAt: Instant,
    val updatedAt: Instant,
    val lastLoginAt: Instant?,
)

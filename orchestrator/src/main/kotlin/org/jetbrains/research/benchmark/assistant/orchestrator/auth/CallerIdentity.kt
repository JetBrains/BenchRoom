package org.jetbrains.research.benchmark.assistant.orchestrator.auth

import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.UserEntity

sealed class CallerIdentity {
    /**
     * A human user authenticated via Google OAuth (email verified by Google) and resolved to
     * their provisioned account.
     */
    data class User(val id: String, val email: String, val role: UserRole) : CallerIdentity() {
        val isAdmin: Boolean get() = role == UserRole.ADMIN
    }

    /** A service account (e.g. the TeamCity pipeline workers) authenticated via HTTP Basic. */
    data class Service(val name: String) : CallerIdentity()
}

fun UserEntity.toCallerIdentity() = CallerIdentity.User(id = id, email = email, role = role)

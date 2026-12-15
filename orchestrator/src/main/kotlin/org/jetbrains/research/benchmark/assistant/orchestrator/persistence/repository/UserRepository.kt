package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity.UserEntity
import java.util.UUID
import kotlin.time.Clock
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.UsersTable

class UserRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {
    // Users are cached for the lifetime of the process, so the auth path costs one DB
    // round-trip per email per restart. Consequence: a role change (promoting an admin via
    // SQL) takes effect on the next backend restart.
    private val cache = InMemoryCache()

    /**
     * Resolves the account for [email], provisioning it on first sight (JIT — the
     * Google-verified email is the registration). Updates `last_login_at` on cache misses,
     * i.e. roughly once per user per backend restart.
     */
    suspend fun findOrCreate(email: String): UserEntity = cache.getOrPutSuspend(::findOrCreate, email) {
        dbQuery {
            val now = Clock.System.now()
            val existing = UsersTable.selectAll()
                .where { UsersTable.email eq email }
                .singleOrNull()
            if (existing != null) {
                UsersTable.update({ UsersTable.email eq email }) { it[lastLoginAt] = now }
                existing.toUserEntity().copy(lastLoginAt = now)
            } else {
                val id = UUID.randomUUID().toString()
                UsersTable.insert {
                    it[UsersTable.id] = id
                    it[UsersTable.email] = email
                    it[role] = UserRole.USER.name
                    it[createdAt] = now
                    it[updatedAt] = now
                    it[lastLoginAt] = now
                }
                UserEntity(id = id, email = email, role = UserRole.USER, createdAt = now, updatedAt = now, lastLoginAt = now)
            }
        }
    }

    /** Email for an owner id, for decorating DTOs. Backed by the same process-lifetime cache. */
    suspend fun emailById(id: String): String? = cache.getOrPutSuspend(::emailById, id) {
        dbQuery {
            UsersTable.selectAll()
                .where { UsersTable.id eq id }
                .singleOrNull()
                ?.let { it[UsersTable.email] }
        }
    }

    private fun ResultRow.toUserEntity() = UserEntity(
        id = this[UsersTable.id],
        email = this[UsersTable.email],
        role = UserRole.valueOf(this[UsersTable.role]),
        createdAt = this[UsersTable.createdAt],
        updatedAt = this[UsersTable.updatedAt],
        lastLoginAt = this[UsersTable.lastLoginAt],
    )
}

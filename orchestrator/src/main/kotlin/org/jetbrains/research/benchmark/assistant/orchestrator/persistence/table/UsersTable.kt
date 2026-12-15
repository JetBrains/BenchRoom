package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole

object UsersTable : Table("users") {
    val id = text("id")
    val email = text("email").uniqueIndex("users_email_uniq")
    val role = text("role").check("users_role_check") { role ->
        role inList UserRole.entries.map { it.name }
    }.default(UserRole.USER.name)
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")
    val lastLoginAt = timestamp("last_login_at").nullable()

    override val primaryKey = PrimaryKey(id)
}

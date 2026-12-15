package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestamp

object CollectionsTable : Table("collections") {
    val id = text("id")
    val tag = text("tag")
    val ownerId = text("owner_id")
        .references(UsersTable.id, ReferenceOption.NO_ACTION, ReferenceOption.NO_ACTION, "collections_owner_id_fkey")
        .index("collections_owner_idx")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    init {
        // Tags are unique per owner, like preset names.
        uniqueIndex("collections_owner_tag_uniq", ownerId, tag)
    }

    override val primaryKey = PrimaryKey(id)
}

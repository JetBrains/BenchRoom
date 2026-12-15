package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import java.util.UUID
import kotlin.time.Clock
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.ownedWithin
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.CollectionsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.UsersTable

class CollectionRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {

    // Explicit condition: pipeline_runs carries an owner FK to users too, so queries that also
    // join runs would make an implicit join ambiguous. The collection's owner is who created it.
    private fun collectionsWithOwner() =
        CollectionsTable.join(UsersTable, JoinType.INNER, CollectionsTable.ownerId, UsersTable.id)

    suspend fun findById(id: String, scope: OwnerScope): Collection? = dbQuery {
        collectionsWithOwner().selectAll()
            .where { (CollectionsTable.id eq id) and ownedWithin(CollectionsTable.ownerId, scope) }
            .map { it.toCollection() }
            .singleOrNull()
    }

    /**
     * Finds collections by tag within [scope]. Tags are unique only per owner, so a user scope
     * (own + shared) may match multiple collections, so the whole list is returned. When a single
     * collection is required, find it by id.
     */
    suspend fun findByTag(tag: String, scope: OwnerScope): List<Collection> = dbQuery {
        collectionsWithOwner().selectAll()
            .where { (CollectionsTable.tag eq tag) and ownedWithin(CollectionsTable.ownerId, scope) }
            .map { it.toCollection() }
    }

    suspend fun listAll(scope: OwnerScope): List<Collection> = dbQuery {
        collectionsWithOwner().selectAll()
            .where { ownedWithin(CollectionsTable.ownerId, scope) }
            .orderBy(CollectionsTable.createdAt to SortOrder.DESC)
            .map { it.toCollection() }
    }

    suspend fun createIfTagFree(tag: String, ownerId: String, ownerEmail: String): Collection? {
        val now = Clock.System.now()
        val collection = Collection(tag = tag, ownerEmail = ownerEmail, createdAt = now, updatedAt = now, id = UUID.randomUUID().toString())
        return createIfTagFree(collection, ownerId)
    }

    /**
     * Returns null when [ownerId] already has a collection named `collection.tag`. The insert itself is the
     * check (via `collections_owner_tag_uniq`), so two concurrent requests for the same name cannot
     * both succeed, and no exception has to be caught.
     */
    suspend fun createIfTagFree(collection: Collection, ownerId: String): Collection? = dbQuery {
        val insertedCount = CollectionsTable.insertIgnore {
            it[id] = collection.id
            it[CollectionsTable.tag] = collection.tag
            it[CollectionsTable.ownerId] = ownerId
            it[createdAt] = collection.createdAt
            it[updatedAt] = collection.updatedAt
        }.insertedCount
        collection.takeIf { insertedCount > 0 }
    }

    enum class TagUpdate { UPDATED, NOT_FOUND, TAG_TAKEN }

    /**
     * Tags are unique per the collection's owner, not the caller: renaming a shared collection
     * conflicts only with the shared owner's other collections. Two concurrent renames to the same
     * tag can both pass the check; the loser's update then hits `collections_owner_tag_uniq`, and
     * Exposed's retry on SQLException (default `maxAttempts`) re-runs this block, where the check
     * now sees the winner's tag. Running this inside an outer transaction would lose that retry.
     */
    suspend fun updateTag(id: String, newTag: String, scope: OwnerScope): TagUpdate = dbQuery {
        val ownerId = CollectionsTable.select(CollectionsTable.ownerId)
            .where { (CollectionsTable.id eq id) and ownedWithin(CollectionsTable.ownerId, scope) }
            .singleOrNull()
            ?.get(CollectionsTable.ownerId)
            ?: return@dbQuery TagUpdate.NOT_FOUND
        val tagTaken = CollectionsTable.select(CollectionsTable.id)
            .where { (CollectionsTable.ownerId eq ownerId) and (CollectionsTable.tag eq newTag) and (CollectionsTable.id neq id) }
            .any()
        if (tagTaken) return@dbQuery TagUpdate.TAG_TAKEN
        CollectionsTable.update({ CollectionsTable.id eq id }) {
            it[tag] = newTag
            it[updatedAt] = Clock.System.now()
        }
        TagUpdate.UPDATED
    }

    private fun ResultRow.toCollection(): Collection = Collection(
        id = this[CollectionsTable.id],
        tag = this[CollectionsTable.tag],
        ownerEmail = this[UsersTable.email],
        createdAt = this[CollectionsTable.createdAt],
        updatedAt = this[CollectionsTable.updatedAt],
    )
}

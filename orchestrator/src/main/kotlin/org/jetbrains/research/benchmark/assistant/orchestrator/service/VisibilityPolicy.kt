package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository

/**
 * The single seam ownership policy goes through: the API edge resolves a caller's [OwnerScope] here
 * once per request and hands it down to the services, so no query site grows its own ownership
 * WHERE clauses. Future policy (teams, share links) is a new implementation or a decorator over an
 * existing one — not edits scattered across query sites.
 */
interface VisibilityPolicy {
    /** Which owners' rows [caller] may see and modify. */
    suspend fun scopeFor(caller: CallerIdentity): OwnerScope
}

/**
 * The current policy:
 * - a user sees and may modify their own rows and the shared user's presets and datasets, but
 *   only their own runs: the shared user is who local unauthenticated runs are attributed to, so
 *   its runs are dev noise to everyone but admins;
 * - admins see and may modify everything;
 * - service accounts (TeamCity workers) see everything — they act on runs users started — but the
 *   API layer refuses them the user-only actions (preset CRUD, starting runs, creating
 *   collections).
 *
 * [sharedOwnerEmail] designates the shared pool's owner. It is configured (not hardcoded) and
 * defaults to the dev fallback user (`dev@localhost`): the identity local unauthenticated runs
 * are attributed to, and the owner all pre-account rows were backfilled to.
 */
class SharedPoolVisibilityPolicy(
    private val userRepo: UserRepository,
    private val sharedOwnerEmail: String,
) : VisibilityPolicy {
    private suspend fun sharedOwnerId(): String = userRepo.findOrCreate(sharedOwnerEmail).id

    override suspend fun scopeFor(caller: CallerIdentity): OwnerScope = when (caller) {
        is CallerIdentity.Service -> OwnerScope.All
        is CallerIdentity.User ->
            if (caller.isAdmin) OwnerScope.All
            // The caller first: lookups that must break owner ties (same-named presets,
            // same-tagged collections) rely on this ordering.
            else OwnerScope.Owners(listOf(caller.id, sharedOwnerId()), runOwnerIds = listOf(caller.id))
    }
}

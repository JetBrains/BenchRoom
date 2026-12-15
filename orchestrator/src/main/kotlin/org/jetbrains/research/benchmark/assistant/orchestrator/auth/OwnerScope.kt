package org.jetbrains.research.benchmark.assistant.orchestrator.auth

/**
 * Which owners' rows a query may return. This is THE single visibility mechanism.
 * Every policy extension lands here and in [VisibilityPolicy], never as
 * ad-hoc WHERE clauses in individual repositories.
 */
sealed interface OwnerScope {
    /** No filtering: admins and service accounts (TeamCity workers act on users' runs). */
    data object All : OwnerScope

    /**
     * Only rows owned by one of these users (the caller + the shared bootstrap user). Runs, and the
     * builds and batches that belong to them, are limited to [runOwnerIds] instead: a user may share
     * presets and datasets without also seeing every run anyone else started in them.
     */
    data class Owners(val ownerIds: List<String>, val runOwnerIds: List<String> = ownerIds) : OwnerScope
}

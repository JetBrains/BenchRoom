package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable

/**
 * Setup commands that got an environment working for a `(owner, repo)`, shared across the
 * orchestrator HTTP contract and the collection pipeline so every task in a repo can reuse them
 * as a hint instead of rediscovering setup from scratch.
 */
@Serializable
data class ProjectSetupCommands(
    val owner: String,
    val repo: String,
    val commands: Map<String, List<String>>,
)

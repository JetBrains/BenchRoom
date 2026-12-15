package org.jetbrains.research.benchmark.assistant.vcs.pr

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create

internal sealed interface BaseCommitResolution {
    data class Resolved(val sha: String) : BaseCommitResolution
    data class Unresolved(val reason: String) : BaseCommitResolution
}

private val logger = LoggerFactory.create(BaseCommitResolution::class)

/**
 * An unresolved base keeps the base ref the platform reports, so the PR is still collected exactly as before
 * base resolution existed instead of being dropped.
 */
internal fun BaseCommitResolution.shaOrFallback(fallback: String, prId: PRIdentifier): String = when (this) {
    is BaseCommitResolution.Resolved -> sha
    is BaseCommitResolution.Unresolved -> {
        logger.warning {
            "Keeping base $fallback for PR ${prId.repoOwner}/${prId.repoName}#${prId.pullNumber}: $reason"
        }
        fallback
    }
}

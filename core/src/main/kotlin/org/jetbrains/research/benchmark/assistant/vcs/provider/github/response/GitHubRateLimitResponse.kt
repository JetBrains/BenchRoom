package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes

@Serializable
internal data class GitHubRateLimitResponse(
    val resources: Resources,
) {
    @Serializable
    data class Resources(
        val core: Info,
        val search: Info,
        val graphql: Info,
    ) {
        fun getRetryTime(): Instant {
            val exhaustedLimits = listOfNotNull(
                core.takeIf { it.remaining == 0 },
                search.takeIf { it.remaining == 0 },
                graphql.takeIf { it.remaining == 0 },
            )

            return exhaustedLimits.maxOfOrNull { it.retryInstant } ?: (Clock.System.now() + 1.minutes)
        }
    }

    @Serializable
    data class Info(
        val limit: Int,
        val remaining: Int,
        val reset: Long,
    ) {
        val retryInstant: Instant
            get() = Instant.fromEpochSeconds(reset)
    }
}

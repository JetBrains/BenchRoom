package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable

@Serializable
enum class BuildState {
    QUEUED,
    RUNNING,
    /** Ended on its own. The pipeline worker reports a failure it caught as FINISHED with an error message. */
    FINISHED,
    /** TeamCity marked the build failed. */
    FAILED,
    /** Stopped before it ended: from BenchRoom, from the TeamCity UI, or removed from the queue. */
    CANCELED,
    UNKNOWN;

    val isTerminal: Boolean
        get() = this == FINISHED || this == FAILED || this == CANCELED
}

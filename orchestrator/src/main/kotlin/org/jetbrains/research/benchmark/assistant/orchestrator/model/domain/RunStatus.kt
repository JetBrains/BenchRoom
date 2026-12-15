package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import kotlin.time.Instant

/** Where a run's TeamCity builds are, as one value for the UI. */
@Serializable
enum class RunStatus {
    /** No build was ever recorded for it, e.g. every launch failed. */
    NOT_STARTED,
    QUEUED,
    RUNNING,
    /** At least one build succeeded; others may have failed or been stopped (the run page shows which). */
    FINISHED,
    /** No build succeeded, and at least one failed. */
    FAILED,
    /** No build succeeded or failed: they were stopped and not restarted. */
    STOPPED,
    /** Its builds predate status tracking, so BenchRoom never learned how they ended. */
    UNKNOWN,
    ;

    companion object {
        /**
         * Only the newest build of each batch counts (the search build is its own batch): a batch that
         * was stopped and then restarted is as far as the restart got.
         *
         * A run that is still working says so first. After that a single successful batch makes the
         * whole run FINISHED, even when others failed or were stopped: the run produced results, and
         * its page breaks the builds down.
         */
        fun of(builds: List<BuildAttempt>): RunStatus {
            if (builds.isEmpty()) return NOT_STARTED
            val current = builds.groupBy { it.batchId }.values.map { attempts -> attempts.maxBy { it.createdAt }.state }
            return when {
                BuildState.RUNNING in current -> RUNNING
                BuildState.QUEUED in current -> QUEUED
                BuildState.FINISHED in current -> FINISHED
                BuildState.FAILED in current -> FAILED
                BuildState.CANCELED in current -> STOPPED
                else -> UNKNOWN
            }
        }
    }
}

/** One TeamCity build of a run. A build the worker reported FINISHED with an error counts as FAILED. */
data class BuildAttempt(val batchId: String?, val state: BuildState, val createdAt: Instant)

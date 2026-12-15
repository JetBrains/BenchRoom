package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

data class Build(
    val id: String,
    val buildConfigId: String,
    val pipelineRunId: String,
    val validationBatchId: String?,
    val status: BuildState,
    val createdAt: Instant,
    val updatedAt: Instant,
    val errorMessage: String?,
) {
    val type: BuildType
        get() = if (validationBatchId == null) BuildType.SEARCH else BuildType.VALIDATION

    /**
     * Ended without getting through its work: stopped, failed, or reported FINISHED with an error by
     * the pipeline worker. Only such a build is worth restarting; a successful one has nothing left.
     */
    val endedUnfinished: Boolean
        get() = status == BuildState.CANCELED || status == BuildState.FAILED ||
            (status == BuildState.FINISHED && errorMessage != null)

    val succeeded: Boolean
        get() = status == BuildState.FINISHED && errorMessage == null

    companion object {
        fun queued(tcBuildId: String, buildConfigId: String, runId: String, batchId: String?): Build {
            val now = Clock.System.now()
            return Build(
                id = tcBuildId,
                buildConfigId = buildConfigId,
                pipelineRunId = runId,
                validationBatchId = batchId,
                status = BuildState.QUEUED,
                createdAt = now,
                updatedAt = now,
                errorMessage = null,
            )
        }

        /**
         * The next attempt at [previous]'s work. A batch's attempts are ordered by createdAt alone, so the restart's is
         * kept later than [previous]'s even when the clock has not moved on: within one tick of the stored timestamps
         * (a millisecond in SQLite) neither attempt would be the newest, and both would count as resumable.
         */
        fun restartOf(previous: Build, tcBuildId: String): Build {
            val restart = queued(tcBuildId, previous.buildConfigId, previous.pipelineRunId, previous.validationBatchId)
            val createdAt = maxOf(restart.createdAt, previous.createdAt + 1.milliseconds)
            return restart.copy(createdAt = createdAt, updatedAt = createdAt)
        }
    }
}

enum class BuildType {
    SEARCH,
    VALIDATION,
}

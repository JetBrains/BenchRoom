package org.jetbrains.research.benchmark.assistant.orchestrator.service

/**
 * How a validation run is split into TeamCity builds. One batch is one build, and a build
 * validates its batch one task at a time (two dockerised projects at once exhaust an agent's RAM), within TeamCity's
 * 8 hour build limit (TeamCity's number, not ours).
 *
 * The launcher splits runs with the same numbers; keep the two in step (frontend/src/lib/validationBatching.ts).
 */
data class BatchLimits(
    /** Working estimate for one task. An average of a wide spread, not an upper bound, hence the margins below. */
    val minutesPerTask: Int,
    /** A full batch costs this × [minutesPerTask] of the build limit; what is left is the margin for slow tasks. */
    val maxTasksPerBatch: Int,
    /** The build queue copes with far more, but it is shared with every other team, so this is what one run may take. */
    val maxParallelBuilds: Int,
    /** What a split the request did not choose aims a build at, rather than at the batch ceiling. */
    val targetBuildMinutes: Int,
) {
    /** Both ceilings at once: [maxParallelBuilds] batches of [maxTasksPerBatch]. */
    val maxTasksPerRun: Int get() = maxTasksPerBatch * maxParallelBuilds

    companion object {
        val STANDARD = BatchLimits(minutesPerTask = 10, maxTasksPerBatch = 40, maxParallelBuilds = 25, targetBuildMinutes = 2 * 60)

        fun of(): BatchLimits = STANDARD
    }
}

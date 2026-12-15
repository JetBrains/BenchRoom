package org.jetbrains.research.benchmark.assistant.statistics

interface SearchStatsCollector {
    /**
     * Records a single completed invocation of [org.jetbrains.research.benchmark.assistant.search.stage.SearchStage.run].
     *
     * Called exactly once per `run()` from the stage's `finally` block, regardless of outcome.
     *
     * @param stageId Identifier of the stage; defaults to the stage's simple class name.
     * @param succeeded `true` when `process` returned without throwing; `false` when it raised
     * a non-cancellation exception.
     * @param itemsProduced Number of outputs returned by `process`. Must be `0` when `succeeded` is `false`.
     * @param elapsedMs Wall-clock duration of the entire `run()` invocation in milliseconds.
     * @param failure The thrown exception when `succeeded` is `false`; ignored when `succeeded` is `true`.
     * `null` is bucketed under `"Unknown"`.
     */
    suspend fun recordStageRun(
        stageId: String,
        succeeded: Boolean,
        itemsProduced: Int,
        elapsedMs: Long,
        failure: Throwable?,
    )

    /**
     * Records the outcome of a single filter evaluation inside [stageId].
     *
     * Called from `passesFilters` once per filter that actually ran. Filters that were
     * short-circuited after an earlier rejection are not reported. [itemId] is a stage-
     * specific identifier for the item being filtered (e.g. `owner/repo#number` for PRs).
     */
    fun recordFilterDecision(stageId: String, filterId: String, itemId: String, accepted: Boolean)

    /**
     * Returns an immutable snapshot of the current counters.
     *
     * Safe to call at any time. Subsequent record calls do not mutate the returned snapshot.
     */
    fun snapshot(): SearchStatistics
}

/**
 * No-op [SearchStatsCollector] used as the default for stages that are not part of an instrumented run
 * (e.g. unit tests that construct a stage directly without wiring statistics).
 *
 * `snapshot()` always returns an empty [SearchStatistics].
 */
object NoopSearchStatsCollector : SearchStatsCollector {
    override suspend fun recordStageRun(
        stageId: String,
        succeeded: Boolean,
        itemsProduced: Int,
        elapsedMs: Long,
        failure: Throwable?,
    ) = Unit

    override fun recordFilterDecision(stageId: String, filterId: String, itemId: String, accepted: Boolean) = Unit

    override fun snapshot(): SearchStatistics = SearchStatistics(stages = emptyMap())
}

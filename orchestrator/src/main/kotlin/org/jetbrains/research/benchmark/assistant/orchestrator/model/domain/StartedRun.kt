package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

/**
 * [batchIds] are the batches whose builds launched, in the order of [launchedBuildIds]; a search run
 * has no batches. [failedBatchIds] are the batches whose builds TeamCity did not accept: their tasks
 * went back to the dataset's pending pool. [reuseMessage] says how many tasks a validation completed
 * from earlier acceptances instead of validating them; null when it reused none. [skipMessage] says how
 * many of the tasks a validation was given it could not take; null when it took them all.
 */
data class StartedRun(
    val pipelineRunId: String,
    val collectionId: String,
    val launchedBuildIds: List<String>,
    val batchIds: List<String> = emptyList(),
    val failedBatchIds: List<String> = emptyList(),
    val reuseMessage: String? = null,
    val skipMessage: String? = null,
)

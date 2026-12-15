package org.jetbrains.research.benchmark.assistant.statistics


import kotlinx.serialization.Serializable

interface ProcessStatistics


// Search stage statistics
@Serializable
data class SearchStatistics(
    val stages: Map<String, StageStatistics>,
): ProcessStatistics


@Serializable
data class StageStatistics(
    val runs: Int,
    val succeeded: Int,
    val failed: Int,
    val itemsProduced: Int,
    val totalElapsedMs: Long,
    val failureReasons: Map<String, Int>,
    val filters: Map<String, FilterStatistics>,
)

@Serializable
data class FilterStatistics(
    val accepted: Int,
    val rejected: Int,
    val acceptedItems: List<String>,
    val rejectedItems: List<String>,
)


// Execution validaiton Statistics
@Serializable
data class ExecutionValidationStatistics(
    val attempted: Int,
    val accepted: Int,
    val rejected: Int,
    // The sum of the stages' times, as before they were recorded apart.
    val totalElapsedMs: Long,
    val executionValidationElapsedMs: Long,
    val dockerfileValidationElapsedMs: Long,
    val imageBakeElapsedMs: Long,
    val rejectionReasons: Map<String, Int>,
    val acceptedInstances: List<String>,
    val rejectedInstances: List<RejectedInstance>,
): ProcessStatistics

@Serializable
data class RejectedInstance(
    val instanceId: String,
    val reason: String,
)

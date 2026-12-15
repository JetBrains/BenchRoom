package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.CollectionTarget
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.SearchPresetSections

@Serializable
data class StartSearchRunRequest(
    val collectionTarget: CollectionTarget,
    val presetName: String,
    override val config: SearchPresetSections? = null,
    val maxTasksToFind: Int,
    val specificCommitHashes: List<String> = emptyList(),
    val specificPrNumbers: List<Int> = emptyList(),
    val specificRepoIdentifiers: List<String> = emptyList(),
    val envParameters: RunEnvParameters? = null,
    val smokeMode: Boolean = false,
) : StartRunRequest {
    override fun toPipelineRunParameters() = PipelineRunParameters(
        presetName = presetName,
        searchParameters = SearchParameters(maxTasksToFind),
        validationParameters = null,
        specificCommitHashes = specificCommitHashes,
        specificPrNumbers = specificPrNumbers,
        specificRepoIdentifiers = specificRepoIdentifiers,
    )
}

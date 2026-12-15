package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Per-execution settings, carried separately from reusable sections in the full configuration.
 * Loaded from `run.json` locally and from the pipeline run row in orchestrator mode.
 */
@Serializable
data class RunParameters(
    // Where this run writes its dataset. Not on [MainConfig]: the orchestrator does not store it.
    @SerialName("dataset_path")
    val datasetPath: String,
    @SerialName("max_tasks_to_validate")
    val maxTasksToValidate: Int,
    @SerialName("max_tasks_to_find")
    val maxTasksToFind: Int = maxTasksToValidate,
    /** A JSON dataset whose tasks are baked without validating them again. */
    @SerialName("bake_input_dataset_path")
    val bakeInputDatasetPath: String? = null,
    // "owner/name", as the orchestrator's specificRepoIdentifiers takes them.
    @SerialName("specific_repo_identifiers")
    val specificRepoIdentifiers: List<String> = emptyList(),
    @SerialName("specific_pr_numbers")
    val specificPrNumbers: List<Int> = emptyList(),
    @SerialName("specific_commit_hashes")
    val specificCommitHashes: List<String> = emptyList(),
    // See PipelineRunParameters.reuseExistingTasks.
    @SerialName("reuse_existing_tasks")
    val reuseExistingTasks: Boolean = true,
) {
    companion object
}

// Targets narrow a search rather than configure one, so a non-empty list replaces the filters with
// the matching sealed variant — the same swap `ConfigRepository` makes from a run's columns.
fun RepoSearchConfig.Search.narrowedTo(params: RunParameters): RepoSearchConfig =
    if (params.specificRepoIdentifiers.isEmpty()) this
    else RepoSearchConfig.SpecificRepositories(
        params.specificRepoIdentifiers.map { identifier ->
            val (owner, name) = identifier.split("/", limit = 2)
                .also { require(it.size == 2) { "Repository identifier must be owner/name, but was '$identifier'" } }
            RepositoryIdentifier(owner = owner, name = name)
        }
    )

fun PRSearchConfig.Search.narrowedTo(params: RunParameters): PRSearchConfig =
    if (params.specificPrNumbers.isEmpty()) this else PRSearchConfig.SpecificPRs(params.specificPrNumbers)

fun CommitSearchConfig.Search.narrowedTo(params: RunParameters): CommitSearchConfig =
    if (params.specificCommitHashes.isEmpty()) this
    else CommitSearchConfig.SpecificCommits(params.specificCommitHashes)

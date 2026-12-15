package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class PRSearchConfig {
    companion object

    @Serializable
    @SerialName("search")
    data class Search(
        @SerialName("complexity_filter")
        val complexityFilter: ComplexityFilterConfig,
        @SerialName("has_code_file_filter")
        val hasCodeFileFilter: HasCodeFileFilterConfig,
        @SerialName("has_test_file_filter")
        val hasTestFileFilter: HasTestFileFilterConfig,
        @SerialName("issue_resolving_filter")
        val issueResolvingFilter: IssueResolvingFilterConfig,
        @SerialName("fully_resolves_issue_filter")
        val fullyResolvesIssueFilter: FullyResolvesIssueFilterConfig,
        @SerialName("test_updated_apis_filter")
        val testUpdatedAPIsFilter: TestUpdatedAPIsFilterConfig,
        @SerialName("excluded_directories_filter")
        val excludedDirectoriesFilter: ExcludedDirectoriesFilterConfig = ExcludedDirectoriesFilterConfig(),
        @SerialName("ai_diff_filter")
        val aiDiffFilter: AIDiffFilterConfig = AIDiffFilterConfig(),
    ) : PRSearchConfig()

    @Serializable
    @SerialName("specific_prs")
    data class SpecificPRs(
        @SerialName("pr_numbers")
        val prNumbers: List<Int>,
    ) : PRSearchConfig()
}

@Serializable
data class ComplexityFilterConfig(
    val enabled: Boolean,
    @SerialName("max_files")
    val maxFiles: Int,
)

@Serializable
data class HasCodeFileFilterConfig(
    val enabled: Boolean,
    @SerialName("file_extensions")
    val fileExtensions: List<String>,
)

@Serializable
data class HasTestFileFilterConfig(
    val enabled: Boolean,
    @SerialName("file_extensions")
    val fileExtensions: List<String>,
)

@Serializable
data class IssueResolvingFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class FullyResolvesIssueFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class TestUpdatedAPIsFilterConfig(
    val enabled: Boolean,
)

/**
 * Rejects a code change that only changes files in [directories] (repository-relative, e.g. `community/`). Shared by
 * the commit and the pull request search; off by default.
 */
@Serializable
data class ExcludedDirectoriesFilterConfig(
    val enabled: Boolean = false,
    val directories: List<String> = emptyList(),
)

/**
 * Asks an LLM whether a code change meets [prompt], a free-text criterion; it passes on `yes` and is rejected on `no`
 * or when the model gives no parseable answer. [model] is a name from the BenchRoom model catalog. Shared by the commit
 * and the pull request search; off by default.
 */
@Serializable
data class AIDiffFilterConfig(
    val enabled: Boolean = false,
    val prompt: String = "",
    val model: String = "",
)

package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class CommitSearchConfig {
    companion object

    @Serializable
    @SerialName("search")
    data class Search(
        @SerialName("complexity_filter")
        val complexityFilter: ComplexityCommitFilterConfig,
        @SerialName("has_code_file_filter")
        val hasCodeFileFilter: HasCodeFileCommitFilterConfig,
        @SerialName("has_test_file_filter")
        val hasTestFileFilter: HasTestFileCommitFilterConfig,
        @SerialName("issue_resolving_filter")
        val issueResolvingFilter: IssueResolvingCommitFilterConfig,
        @SerialName("fully_resolves_issue_filter")
        val fullyResolvesIssueFilter: FullyResolvesIssueCommitFilterConfig,
        @SerialName("test_updated_apis_filter")
        val testUpdatedAPIsFilter: TestUpdatedAPIsCommitFilterConfig,
        @SerialName("has_single_parent_filter")
        val hasSingleParentFilter: HasSingleParentFilterConfig,
        @SerialName("excluded_directories_filter")
        val excludedDirectoriesFilter: ExcludedDirectoriesFilterConfig = ExcludedDirectoriesFilterConfig(),
        @SerialName("ai_diff_filter")
        val aiDiffFilter: AIDiffFilterConfig = AIDiffFilterConfig(),
    ) : CommitSearchConfig()

    @Serializable
    @SerialName("specific_commits")
    data class SpecificCommits(
        @SerialName("commit_hashes")
        val commitHashes: List<String>,
    ) : CommitSearchConfig()
}

@Serializable
data class ComplexityCommitFilterConfig(
    val enabled: Boolean,
    @SerialName("max_files")
    val maxFiles: Int,
)

@Serializable
data class HasCodeFileCommitFilterConfig(
    val enabled: Boolean,
    @SerialName("file_extensions")
    val fileExtensions: List<String>,
)

@Serializable
data class HasTestFileCommitFilterConfig(
    val enabled: Boolean,
    @SerialName("file_extensions")
    val fileExtensions: List<String>,
)

@Serializable
data class IssueResolvingCommitFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class FullyResolvesIssueCommitFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class TestUpdatedAPIsCommitFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class HasSingleParentFilterConfig(
    val enabled: Boolean,
)

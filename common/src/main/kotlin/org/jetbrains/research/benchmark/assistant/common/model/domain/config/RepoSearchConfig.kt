package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed class RepoSearchConfig {
    companion object

    @Serializable
    @SerialName("search")
    data class Search(
        @SerialName("language_filter")
        val languageFilter: LanguageFilterConfig,
        @SerialName("english_language_filter")
        val englishLanguageFilter: EnglishLanguageFilterConfig,
        @SerialName("star_count_filter")
        val starCountFilter: StarCountFilterConfig,
        @SerialName("is_archived_filter")
        val isArchivedFilter: IsArchivedFilterConfig,
        @SerialName("contains_file_filter")
        val containsFileFilter: ContainsFileFilterConfig,
        @SerialName("has_dependency_filter")
        val hasDependencyFilter: HasDependencyFilterConfig,
        @SerialName("has_parent_dependency_filter")
        val hasParentDependencyFilter: HasParentDependencyFilterConfig,
        @SerialName("test_file_count_filter")
        val testFileCountFilter: TestFileCountFilterConfig,
        @SerialName("has_recent_commit_filter")
        val hasRecentCommitFilter: HasRecentCommitFilterConfig,
        @SerialName("has_recent_issue_resolving_merged_pr_filter")
        val hasRecentIssueResolvingMergedPRFilterConfig: HasRecentIssueResolvingMergedPRFilterConfig,
        @SerialName("production_code_filter")
        val productionCodeFilter: ProductionCodeFilterConfig,
        @SerialName("topic_filter")
        val topicFilter: TopicFilterConfig,
        // Defaulted so configs saved before these filters existed still deserialize; an absent filter
        // means it was never configured, i.e. disabled.
        @SerialName("is_internal_filter")
        val isInternalFilter: IsInternalFilterConfig = IsInternalFilterConfig(enabled = false),
        @SerialName("file_content_matches_filter")
        val fileContentMatchesFilter: FileContentMatchesFilterConfig = FileContentMatchesFilterConfig(enabled = false),
    ) : RepoSearchConfig()

    @Serializable
    @SerialName("specific_repositories")
    data class SpecificRepositories(
        val repositories: List<RepositoryIdentifier>,
    ) : RepoSearchConfig()
}

@Serializable
data class RepositoryIdentifier(
    val owner: String,
    val name: String,
)

@Serializable
data class LanguageFilterConfig(
    val enabled: Boolean,
    val language: String,
)

@Serializable
data class EnglishLanguageFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class StarCountFilterConfig(
    val enabled: Boolean,
    @SerialName("min_stars")
    val minStars: Int,
    @SerialName("max_stars")
    val maxStars: Int? = null,
)

@Serializable
data class IsArchivedFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class ContainsFileFilterConfig(
    val enabled: Boolean,
    @SerialName("contains_all_files")
    val containsAllFiles: List<String>,
    @SerialName("contains_at_least_one_files")
    val containsAtLeastOneFiles: List<String>,
)

@Serializable
data class HasDependencyFilterConfig(
    val enabled: Boolean,
    @SerialName("has_all_dependencies")
    val hasAllDependencies: List<String> = emptyList(),
    @SerialName("has_at_least_one_dependencies")
    val hasAtLeastOneDependencies: List<String> = emptyList(),
)

@Serializable
data class HasParentDependencyFilterConfig(
    val enabled: Boolean,
    // A project has one parent, so there is no "all of" counterpart: the patterns are alternatives.
    @SerialName("has_at_least_one_parent_dependencies")
    val hasAtLeastOneParentDependencies: List<String> = emptyList(),
)

@Serializable
data class TestFileCountFilterConfig(
    val enabled: Boolean,
    @SerialName("min_test_files")
    val minTestFiles: Int,
)

@Serializable
data class HasRecentCommitFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class HasRecentIssueResolvingMergedPRFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class ProductionCodeFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class TopicFilterConfig(
    val enabled: Boolean,
    val topic: String,
)

@Serializable
data class IsInternalFilterConfig(
    val enabled: Boolean,
)

@Serializable
data class FileContentMatchesFilterConfig(
    val enabled: Boolean,
    @SerialName("file_path_suffixes")
    val filePathSuffixes: List<String> = emptyList(),
    @SerialName("required_groups")
    val requiredGroups: List<List<String>> = emptyList(),
    @SerialName("max_files_to_read")
    val maxFilesToRead: Int = 20,
    @SerialName("max_depth")
    val maxDepth: Int = 2,
)


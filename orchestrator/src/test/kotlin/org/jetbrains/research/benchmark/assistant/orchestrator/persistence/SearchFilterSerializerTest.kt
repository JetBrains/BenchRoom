package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchFilterSerializerTest {

    @Serializable
    private data class SimpleFilter(
        val value: String,
    )

    @Serializable
    private data class SimpleSearch(
        @SerialName("first_filter")
        val firstFilter: SimpleFilter,
        @SerialName("second_filter")
        val secondFilter: SimpleFilter,
    )

    @Test
    fun `all filters are included regardless of their content`() {
        val search = SimpleSearch(
            firstFilter = SimpleFilter(value = "a"),
            secondFilter = SimpleFilter(value = "b"),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        assertEquals(setOf("first_filter", "second_filter"), result.keys)
    }

    @Test
    fun `prefix is prepended to all filter keys`() {
        val search = SimpleSearch(
            firstFilter = SimpleFilter(value = "a"),
            secondFilter = SimpleFilter(value = "b"),
        )
        val result = SearchFilterSerializer.toNamedFilters(search, prefix = "my_prefix")

        assertEquals(setOf("my_prefix.first_filter", "my_prefix.second_filter"), result.keys)
    }

    @Test
    fun `without prefix keys have no prefix`() {
        val search = SimpleSearch(
            firstFilter = SimpleFilter(value = "a"),
            secondFilter = SimpleFilter(value = "b"),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        assertEquals(setOf("first_filter", "second_filter"), result.keys)
    }

    @Test
    fun `json string for filter matches serialized form`() {
        val search = SimpleSearch(
            firstFilter = SimpleFilter(value = "hello"),
            secondFilter = SimpleFilter(value = "world"),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        assertTrue(result["first_filter"]!!.contains("\"value\":\"hello\""))
        assertTrue(result["second_filter"]!!.contains("\"value\":\"world\""))
    }

    @Test
    fun `commit search filters all have correct keys`() {
        val search = CommitSearchConfig.Search(
            complexityFilter = ComplexityCommitFilterConfig(enabled = true, maxFiles = 5),
            hasCodeFileFilter = HasCodeFileCommitFilterConfig(enabled = false, fileExtensions = listOf(".kt")),
            hasTestFileFilter = HasTestFileCommitFilterConfig(enabled = true, fileExtensions = listOf(".kt")),
            issueResolvingFilter = IssueResolvingCommitFilterConfig(enabled = false),
            fullyResolvesIssueFilter = FullyResolvesIssueCommitFilterConfig(enabled = true),
            testUpdatedAPIsFilter = TestUpdatedAPIsCommitFilterConfig(enabled = false),
            hasSingleParentFilter = HasSingleParentFilterConfig(enabled = true),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        assertEquals(
            setOf(
                "complexity_filter",
                "has_code_file_filter",
                "has_test_file_filter",
                "issue_resolving_filter",
                "fully_resolves_issue_filter",
                "test_updated_apis_filter",
                "has_single_parent_filter",
                "excluded_directories_filter",
                "ai_diff_filter",
            ),
            result.keys
        )
    }

    @Test
    fun `pr search filters all have correct keys`() {
        val search = PRSearchConfig.Search(
            complexityFilter = ComplexityFilterConfig(enabled = true, maxFiles = 3),
            hasCodeFileFilter = HasCodeFileFilterConfig(enabled = true, fileExtensions = listOf(".java")),
            hasTestFileFilter = HasTestFileFilterConfig(enabled = false, fileExtensions = listOf(".java")),
            issueResolvingFilter = IssueResolvingFilterConfig(enabled = true),
            fullyResolvesIssueFilter = FullyResolvesIssueFilterConfig(enabled = false),
            testUpdatedAPIsFilter = TestUpdatedAPIsFilterConfig(enabled = false),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        assertEquals(
            setOf(
                "complexity_filter",
                "has_code_file_filter",
                "has_test_file_filter",
                "issue_resolving_filter",
                "fully_resolves_issue_filter",
                "test_updated_apis_filter",
                "excluded_directories_filter",
                "ai_diff_filter",
            ),
            result.keys
        )
    }

    @Test
    fun `repo search filters all have correct keys`() {
        val search = RepoSearchConfig.Search(
            languageFilter = LanguageFilterConfig(enabled = true, language = "Kotlin"),
            englishLanguageFilter = EnglishLanguageFilterConfig(enabled = false),
            starCountFilter = StarCountFilterConfig(enabled = true, minStars = 100),
            isArchivedFilter = IsArchivedFilterConfig(enabled = false),
            containsFileFilter = ContainsFileFilterConfig(
                enabled = true,
                containsAllFiles = listOf("pom.xml"),
                containsAtLeastOneFiles = emptyList(),
            ),
            hasDependencyFilter = HasDependencyFilterConfig(enabled = false, hasAllDependencies = listOf("junit")),
            hasParentDependencyFilter = HasParentDependencyFilterConfig(enabled = true, hasAtLeastOneParentDependencies = listOf("spring")),
            testFileCountFilter = TestFileCountFilterConfig(enabled = false, minTestFiles = 5),
            hasRecentCommitFilter = HasRecentCommitFilterConfig(enabled = true),
            hasRecentIssueResolvingMergedPRFilterConfig = HasRecentIssueResolvingMergedPRFilterConfig(enabled = false),
            productionCodeFilter = ProductionCodeFilterConfig(enabled = true),
            topicFilter = TopicFilterConfig(enabled = false, topic = "ml"),
            isInternalFilter = IsInternalFilterConfig(enabled = false),
            fileContentMatchesFilter = FileContentMatchesFilterConfig(enabled = false),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        assertEquals(
            setOf(
                "language_filter",
                "english_language_filter",
                "star_count_filter",
                "is_archived_filter",
                "contains_file_filter",
                "has_dependency_filter",
                "has_parent_dependency_filter",
                "test_file_count_filter",
                "has_recent_commit_filter",
                "has_recent_issue_resolving_merged_pr_filter",
                "production_code_filter",
                "topic_filter",
                "is_internal_filter",
                "file_content_matches_filter",
            ),
            result.keys
        )
    }

    @Test
    fun `repo search filter json contains expected fields`() {
        val search = RepoSearchConfig.Search(
            languageFilter = LanguageFilterConfig(enabled = true, language = "Kotlin"),
            englishLanguageFilter = EnglishLanguageFilterConfig(enabled = false),
            starCountFilter = StarCountFilterConfig(enabled = true, minStars = 42),
            isArchivedFilter = IsArchivedFilterConfig(enabled = false),
            containsFileFilter = ContainsFileFilterConfig(
                enabled = true,
                containsAllFiles = emptyList(),
                containsAtLeastOneFiles = emptyList(),
            ),
            hasDependencyFilter = HasDependencyFilterConfig(enabled = false, hasAllDependencies = emptyList()),
            hasParentDependencyFilter = HasParentDependencyFilterConfig(enabled = true),
            testFileCountFilter = TestFileCountFilterConfig(enabled = false, minTestFiles = 1),
            hasRecentCommitFilter = HasRecentCommitFilterConfig(enabled = true),
            hasRecentIssueResolvingMergedPRFilterConfig = HasRecentIssueResolvingMergedPRFilterConfig(enabled = false),
            productionCodeFilter = ProductionCodeFilterConfig(enabled = true),
            topicFilter = TopicFilterConfig(enabled = false, topic = "ai"),
            isInternalFilter = IsInternalFilterConfig(enabled = false),
            fileContentMatchesFilter = FileContentMatchesFilterConfig(enabled = false),
        )
        val result = SearchFilterSerializer.toNamedFilters(search)

        val starCountJson = result["star_count_filter"]!!
        assertTrue(starCountJson.contains("\"min_stars\":42"))

        val languageJson = result["language_filter"]!!
        assertTrue(languageJson.contains("\"language\":\"Kotlin\""))
    }

    @Test
    fun `fromNamedFilters roundtrip restores commit search`() {
        val original = CommitSearchConfig.Search(
            complexityFilter = ComplexityCommitFilterConfig(enabled = true, maxFiles = 5),
            hasCodeFileFilter = HasCodeFileCommitFilterConfig(enabled = false, fileExtensions = listOf(".kt")),
            hasTestFileFilter = HasTestFileCommitFilterConfig(enabled = true, fileExtensions = listOf(".kt")),
            issueResolvingFilter = IssueResolvingCommitFilterConfig(enabled = false),
            fullyResolvesIssueFilter = FullyResolvesIssueCommitFilterConfig(enabled = true),
            testUpdatedAPIsFilter = TestUpdatedAPIsCommitFilterConfig(enabled = false),
            hasSingleParentFilter = HasSingleParentFilterConfig(enabled = true),
        )
        val filters = SearchFilterSerializer.toNamedFilters(original, prefix = "commit_search")

        val restored = SearchFilterSerializer.fromNamedFilters<CommitSearchConfig.Search>("commit_search", filters)

        assertEquals(original, restored)
    }

    @Test
    fun `fromNamedFilters roundtrip restores pr search`() {
        val original = PRSearchConfig.Search(
            complexityFilter = ComplexityFilterConfig(enabled = true, maxFiles = 3),
            hasCodeFileFilter = HasCodeFileFilterConfig(enabled = true, fileExtensions = listOf(".java")),
            hasTestFileFilter = HasTestFileFilterConfig(enabled = false, fileExtensions = listOf(".java")),
            issueResolvingFilter = IssueResolvingFilterConfig(enabled = true),
            fullyResolvesIssueFilter = FullyResolvesIssueFilterConfig(enabled = false),
            testUpdatedAPIsFilter = TestUpdatedAPIsFilterConfig(enabled = false),
        )
        val filters = SearchFilterSerializer.toNamedFilters(original, prefix = "pr_search")

        val restored = SearchFilterSerializer.fromNamedFilters<PRSearchConfig.Search>("pr_search", filters)

        assertEquals(original, restored)
    }

    @Test
    fun `fromNamedFilters roundtrip restores repo search`() {
        val original = RepoSearchConfig.Search(
            languageFilter = LanguageFilterConfig(enabled = true, language = "Kotlin"),
            englishLanguageFilter = EnglishLanguageFilterConfig(enabled = false),
            starCountFilter = StarCountFilterConfig(enabled = true, minStars = 42),
            isArchivedFilter = IsArchivedFilterConfig(enabled = false),
            containsFileFilter = ContainsFileFilterConfig(
                enabled = true,
                containsAllFiles = listOf("pom.xml"),
                containsAtLeastOneFiles = emptyList(),
            ),
            hasDependencyFilter = HasDependencyFilterConfig(enabled = false, hasAllDependencies = listOf("junit")),
            hasParentDependencyFilter = HasParentDependencyFilterConfig(enabled = true, hasAtLeastOneParentDependencies = listOf("spring")),
            testFileCountFilter = TestFileCountFilterConfig(enabled = false, minTestFiles = 5),
            hasRecentCommitFilter = HasRecentCommitFilterConfig(enabled = true),
            hasRecentIssueResolvingMergedPRFilterConfig = HasRecentIssueResolvingMergedPRFilterConfig(enabled = false),
            productionCodeFilter = ProductionCodeFilterConfig(enabled = true),
            topicFilter = TopicFilterConfig(enabled = false, topic = "ml"),
            isInternalFilter = IsInternalFilterConfig(enabled = false),
            fileContentMatchesFilter = FileContentMatchesFilterConfig(enabled = false),
        )
        val filters = SearchFilterSerializer.toNamedFilters(original, prefix = "repo_search")

        val restored = SearchFilterSerializer.fromNamedFilters<RepoSearchConfig.Search>("repo_search", filters)

        assertEquals(original, restored)
    }

    @Test
    fun `fromNamedFilters tolerates repo search data missing newer filters`() {
        // Reproduces a preset saved before is_internal_filter and file_content_matches_filter existed:
        // only the original repo_search keys are stored. Such data must still deserialize, with the
        // newer filters falling back to their (disabled) defaults rather than throwing.
        val original = RepoSearchConfig.Search(
            languageFilter = LanguageFilterConfig(enabled = true, language = "Kotlin"),
            englishLanguageFilter = EnglishLanguageFilterConfig(enabled = false),
            starCountFilter = StarCountFilterConfig(enabled = true, minStars = 42),
            isArchivedFilter = IsArchivedFilterConfig(enabled = false),
            containsFileFilter = ContainsFileFilterConfig(
                enabled = true,
                containsAllFiles = listOf("pom.xml"),
                containsAtLeastOneFiles = emptyList(),
            ),
            hasDependencyFilter = HasDependencyFilterConfig(enabled = false, hasAllDependencies = listOf("junit")),
            hasParentDependencyFilter = HasParentDependencyFilterConfig(enabled = true, hasAtLeastOneParentDependencies = listOf("spring")),
            testFileCountFilter = TestFileCountFilterConfig(enabled = false, minTestFiles = 5),
            hasRecentCommitFilter = HasRecentCommitFilterConfig(enabled = true),
            hasRecentIssueResolvingMergedPRFilterConfig = HasRecentIssueResolvingMergedPRFilterConfig(enabled = false),
            productionCodeFilter = ProductionCodeFilterConfig(enabled = true),
            topicFilter = TopicFilterConfig(enabled = false, topic = "ml"),
        )
        val storedFilters = SearchFilterSerializer.toNamedFilters(original, prefix = "repo_search")
            .filterKeys {
                it != "repo_search.is_internal_filter" && it != "repo_search.file_content_matches_filter"
            }

        val restored = SearchFilterSerializer.fromNamedFilters<RepoSearchConfig.Search>("repo_search", storedFilters)

        assertEquals(IsInternalFilterConfig(enabled = false), restored.isInternalFilter)
        assertEquals(FileContentMatchesFilterConfig(enabled = false), restored.fileContentMatchesFilter)
        assertEquals(original.languageFilter, restored.languageFilter)
    }

    @Test
    fun `fromNamedFilters ignores filter parameters the config model does not declare`() {
        val filters = storedRepoSearchFilters(
            hasDependencyFilterJson = """{"enabled":true,"has_all_dependencies":["junit"],"withdrawn_parameter":7}"""
        )

        val restored = SearchFilterSerializer.fromNamedFilters<RepoSearchConfig.Search>("repo_search", filters)

        assertEquals(true, restored.hasDependencyFilter.enabled)
        assertEquals(listOf("junit"), restored.hasDependencyFilter.hasAllDependencies)
    }

    @Test
    fun `fromNamedFilters defaults filter parameters absent from stored data`() {
        val filters = storedRepoSearchFilters(
            hasDependencyFilterJson = """{"enabled":true,"has_all_dependencies":["junit"]}"""
        )

        val restored = SearchFilterSerializer.fromNamedFilters<RepoSearchConfig.Search>("repo_search", filters)

        assertEquals(listOf("junit"), restored.hasDependencyFilter.hasAllDependencies)
        assertEquals(emptyList<String>(), restored.hasDependencyFilter.hasAtLeastOneDependencies)
    }

    private fun storedRepoSearchFilters(hasDependencyFilterJson: String) = mapOf(
        "repo_search.language_filter" to """{"enabled":true,"language":"Kotlin"}""",
        "repo_search.english_language_filter" to """{"enabled":false}""",
        "repo_search.star_count_filter" to """{"enabled":true,"min_stars":100}""",
        "repo_search.is_archived_filter" to """{"enabled":false}""",
        "repo_search.contains_file_filter" to """{"enabled":false,"contains_all_files":[],"contains_at_least_one_files":[]}""",
        "repo_search.has_dependency_filter" to hasDependencyFilterJson,
        "repo_search.has_parent_dependency_filter" to """{"enabled":false,"has_at_least_one_parent_dependencies":[]}""",
        "repo_search.test_file_count_filter" to """{"enabled":false,"min_test_files":1}""",
        "repo_search.has_recent_commit_filter" to """{"enabled":true}""",
        "repo_search.has_recent_issue_resolving_merged_pr_filter" to """{"enabled":false}""",
        "repo_search.production_code_filter" to """{"enabled":true}""",
        "repo_search.topic_filter" to """{"enabled":false,"topic":"ml"}""",
        "repo_search.is_internal_filter" to """{"enabled":false}""",
        "repo_search.file_content_matches_filter" to
            """{"enabled":false,"file_path_suffixes":[],"required_groups":[],"max_files_to_read":20,"max_depth":2}""",
    )
}

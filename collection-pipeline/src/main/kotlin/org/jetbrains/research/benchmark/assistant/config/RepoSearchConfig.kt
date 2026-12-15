package org.jetbrains.research.benchmark.assistant.config

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.HasRecentCommitFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.ContainsFileFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.FileContentMatchesFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.HasDependencyFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.HasParentDependencyFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.IsArchivedFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.HasRecentIssueResolvingMergedPRFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.LanguageFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.EnglishLanguageFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.IsInternalFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.ProductionCodeFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.TestFileCountFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.TopicsFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.StarCountFilter

data class RepoFilterDependencyContext(
    val vcs: VersionControlServices,
    val cutoffDate: Instant,
    val productionCodeDetector: AIJudge<Repository, Boolean>,
)

interface RepoFilterConfig {
    val enabled: Boolean
    fun build(context: RepoFilterDependencyContext): RepositoryFilter
}

private fun repoFilterConfig(
    enabled: Boolean,
    factory: RepoFilterDependencyContext.() -> RepositoryFilter,
): RepoFilterConfig = object : RepoFilterConfig {
    override val enabled = enabled
    override fun build(context: RepoFilterDependencyContext) = context.factory()
}

private fun LanguageFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { LanguageFilter(language, vcs.repoService) }

private fun EnglishLanguageFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { EnglishLanguageFilter() }

private fun StarCountFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { StarCountFilter(minStars, maxStars, vcs.repoService) }

private fun IsArchivedFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { IsArchivedFilter() }

private fun ContainsFileFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { ContainsFileFilter(containsAllFiles, containsAtLeastOneFiles, vcs.repoService) }

private fun HasDependencyFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { HasDependencyFilter(hasAllDependencies, hasAtLeastOneDependencies, vcs.repoService) }

private fun HasParentDependencyFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { HasParentDependencyFilter(hasAtLeastOneParentDependencies, vcs.repoService) }

private fun TestFileCountFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { TestFileCountFilter(minTestFiles, vcs.repoService) }

private fun HasRecentCommitFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { HasRecentCommitFilter(cutoffDate, vcs.repoService) }

private fun HasRecentIssueResolvingMergedPRFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { HasRecentIssueResolvingMergedPRFilter(cutoffDate, vcs.repoService) }

private fun ProductionCodeFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { ProductionCodeFilter(productionCodeDetector) }

private fun TopicFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { TopicsFilter(topic, vcs.repoService) }

private fun IsInternalFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) { IsInternalFilter(vcs.repoService) }

private fun FileContentMatchesFilterConfig.toRepoFilterConfig() =
    repoFilterConfig(enabled) {
        FileContentMatchesFilter(
            filePathSuffixes = filePathSuffixes,
            requiredGroups = requiredGroups.map { group ->
                FileContentMatchesFilter.Group(group.map { Regex(it) })
            },
            repoService = vcs.repoService,
            maxFilesToRead = maxFilesToRead,
            maxDepth = maxDepth,
        )
    }

fun RepoSearchConfig.Search.buildRepoFilters(context: RepoFilterDependencyContext): List<RepositoryFilter> =
    listOf(
        languageFilter.toRepoFilterConfig(),
        englishLanguageFilter.toRepoFilterConfig(),
        starCountFilter.toRepoFilterConfig(),
        isArchivedFilter.toRepoFilterConfig(),
        containsFileFilter.toRepoFilterConfig(),
        hasDependencyFilter.toRepoFilterConfig(),
        hasParentDependencyFilter.toRepoFilterConfig(),
        testFileCountFilter.toRepoFilterConfig(),
        hasRecentCommitFilter.toRepoFilterConfig(),
        hasRecentIssueResolvingMergedPRFilterConfig.toRepoFilterConfig(),
        productionCodeFilter.toRepoFilterConfig(),
        topicFilter.toRepoFilterConfig(),
        isInternalFilter.toRepoFilterConfig(),
        fileContentMatchesFilter.toRepoFilterConfig()
    )
        .filter { it.enabled }
        .map { it.build(context) }

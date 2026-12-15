package org.jetbrains.research.benchmark.assistant.config

import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId
import org.jetbrains.research.benchmark.assistant.vcs.NotAlreadyInDatasetFilter
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.filters.*

data class FilterDependencyContext(
    val vcs: VersionControlServices,
    val patchValidator: AIJudge<String, Boolean>,
    /** What search skips the changes of: the ones the dataset already holds. */
    val dataset: DatasetMembership,
    val promptExecutor: PromptExecutor,
)

interface FilterConfig {
    val enabled: Boolean
    fun build(context: FilterDependencyContext): PullRequestFilter
}

private fun filterConfig(
    enabled: Boolean,
    factory: FilterDependencyContext.() -> PullRequestFilter,
): FilterConfig = object : FilterConfig {
    override val enabled = enabled
    override fun build(context: FilterDependencyContext) = context.factory()
}

private fun ComplexityFilterConfig.toFilterConfig() =
    filterConfig(enabled) { ComplexityFilter(vcs.prService, maxFiles) }

private fun HasCodeFileFilterConfig.toFilterConfig() =
    filterConfig(enabled) { HasCodeFileFilter(fileExtensions, vcs.prService) }

private fun HasTestFileFilterConfig.toFilterConfig() =
    filterConfig(enabled) { HasTestFileFilter(fileExtensions, vcs.prService) }

private fun IssueResolvingFilterConfig.toFilterConfig() =
    filterConfig(enabled) { IssueResolvingFilter(vcs.issueService, vcs.prService) }

private fun FullyResolvesIssueFilterConfig.toFilterConfig() =
    filterConfig(enabled) { FullyResolvesIssueFilter(vcs.issueService, vcs.commitService) }

private fun ExcludedDirectoriesFilterConfig.toFilterConfig() =
    filterConfig(enabled) { ExcludedDirectoriesFilter(directories, vcs.prService) }

private fun TestUpdatedAPIsFilterConfig.toFilterConfig() =
    filterConfig(enabled) { TestUpdatedAPIsFilter(patchValidator, vcs.prService) }

private fun AIDiffFilterConfig.toFilterConfig() =
    filterConfig(enabled) { AIDiffFilter(judge(promptExecutor), vcs.prService) }

fun PRSearchConfig.Search.buildPRFilters(context: FilterDependencyContext): List<PullRequestFilter> =
    listOf(NotAlreadyInDatasetFilter(context.dataset, PullRequest::taskInstanceId)) +
        listOf(
            // Before the filters that call the issue tracker or an LLM: it only reads the changed paths
            excludedDirectoriesFilter.toFilterConfig(),
            complexityFilter.toFilterConfig(),
            hasCodeFileFilter.toFilterConfig(),
            hasTestFileFilter.toFilterConfig(),
            issueResolvingFilter.toFilterConfig(),
            fullyResolvesIssueFilter.toFilterConfig(),
            testUpdatedAPIsFilter.toFilterConfig(),
            aiDiffFilter.toFilterConfig(),
        )
            .filter { it.enabled }
            .map { it.build(context) }

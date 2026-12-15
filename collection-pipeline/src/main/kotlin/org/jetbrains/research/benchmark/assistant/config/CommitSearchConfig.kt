package org.jetbrains.research.benchmark.assistant.config

import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId
import org.jetbrains.research.benchmark.assistant.vcs.NotAlreadyInDatasetFilter
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.filters.*

data class CommitFilterDependencyContext(
    val vcs: VersionControlServices,
    val patchValidator: AIJudge<String, Boolean>,
    /** What search skips the changes of: the ones the dataset already holds. */
    val dataset: DatasetMembership,
    val promptExecutor: PromptExecutor,
)

interface CommitFilterConfig {
    val enabled: Boolean
    fun build(context: CommitFilterDependencyContext): CommitFilter
}

private fun commitFilterConfig(
    enabled: Boolean,
    factory: CommitFilterDependencyContext.() -> CommitFilter,
): CommitFilterConfig = object : CommitFilterConfig {
    override val enabled = enabled
    override fun build(context: CommitFilterDependencyContext) = context.factory()
}

private fun ComplexityCommitFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { ComplexityCommitFilter(vcs.commitService, maxFiles) }

private fun HasCodeFileCommitFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { HasCodeFileCommitFilter(vcs.commitService, fileExtensions) }

private fun HasTestFileCommitFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { HasTestFileCommitFilter(vcs.commitService, fileExtensions) }

private fun IssueResolvingCommitFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { IssueResolvingCommitFilter(vcs.issueService) }

private fun FullyResolvesIssueCommitFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { FullyResolvesIssueCommitFilter(vcs.issueService, vcs.commitService) }

private fun TestUpdatedAPIsCommitFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { TestNewAPIsCommitFilter(patchValidator, vcs.commitService) }

private fun ExcludedDirectoriesFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { ExcludedDirectoriesCommitFilter(vcs.commitService, directories) }

private fun HasSingleParentFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { HasSingleParentFilter() }

private fun AIDiffFilterConfig.toCommitFilterConfig() =
    commitFilterConfig(enabled) { AIDiffCommitFilter(judge(promptExecutor), vcs.commitService) }

fun CommitSearchConfig.Search.buildCommitFilters(context: CommitFilterDependencyContext): List<CommitFilter> =
    listOf(NotAlreadyInDatasetFilter(context.dataset, Commit::taskInstanceId)) +
        listOf(
            // Before the filters that call the issue tracker or an LLM: it only reads the changed paths
            excludedDirectoriesFilter.toCommitFilterConfig(),
            complexityFilter.toCommitFilterConfig(),
            hasCodeFileFilter.toCommitFilterConfig(),
            hasTestFileFilter.toCommitFilterConfig(),
            issueResolvingFilter.toCommitFilterConfig(),
            fullyResolvesIssueFilter.toCommitFilterConfig(),
            testUpdatedAPIsFilter.toCommitFilterConfig(),
            hasSingleParentFilter.toCommitFilterConfig(),
            aiDiffFilter.toCommitFilterConfig(),
        )
            .filter { it.enabled }
            .map { it.build(context) }

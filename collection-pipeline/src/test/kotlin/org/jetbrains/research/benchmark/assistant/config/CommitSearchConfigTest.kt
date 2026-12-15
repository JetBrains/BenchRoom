package org.jetbrains.research.benchmark.assistant.config

import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CommitSearchConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ComplexityCommitFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.FullyResolvesIssueCommitFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.HasCodeFileCommitFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.HasSingleParentFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.HasTestFileCommitFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueResolvingCommitFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.TestUpdatedAPIsCommitFilterConfig
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.NotAlreadyInDatasetFilter
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.passesFilters
import kotlin.test.Test
import kotlin.test.assertEquals

class CommitSearchConfigTest {

    private val heldCommit = dummyCommit(sha = "aaaaaaa0123456789")
    private val freshCommit = dummyCommit(sha = "bbbbbbb0123456789")

    private val dataset = DatasetMembership { it == SWETaskBuilder.factory(heldCommit).instanceId }

    @Test
    fun `with every configurable filter disabled a commit the dataset holds is dropped`() = runTest {
        val filters = search(filtersEnabled = false).buildCommitFilters(context())

        assertEquals(listOf(freshCommit), listOf(heldCommit, freshCommit).filter { passesFilters(it, filters) })
    }

    @Test
    fun `a commit the dataset holds is dropped before any configurable filter is consulted`() = runTest {
        val filters = search(filtersEnabled = true).buildCommitFilters(context())
        val decisions = mutableListOf<Pair<String, Boolean>>()

        passesFilters(heldCommit, filters) { filterId, accepted -> decisions += filterId to accepted }

        val dedupFilterId = NotAlreadyInDatasetFilter(dataset, Commit::taskInstanceId).filterId
        assertEquals(listOf(dedupFilterId to false), decisions)
    }

    private fun context(dataset: DatasetMembership = this.dataset) = CommitFilterDependencyContext(
        vcs = mockk(relaxed = true),
        patchValidator = mockk(relaxed = true),
        dataset = dataset,
        promptExecutor = mockk(relaxed = true),
    )

    private fun search(filtersEnabled: Boolean) = CommitSearchConfig.Search(
        complexityFilter = ComplexityCommitFilterConfig(filtersEnabled, maxFiles = 30),
        hasCodeFileFilter = HasCodeFileCommitFilterConfig(filtersEnabled, fileExtensions = listOf(".kt")),
        hasTestFileFilter = HasTestFileCommitFilterConfig(filtersEnabled, fileExtensions = listOf(".kt")),
        issueResolvingFilter = IssueResolvingCommitFilterConfig(filtersEnabled),
        fullyResolvesIssueFilter = FullyResolvesIssueCommitFilterConfig(filtersEnabled),
        testUpdatedAPIsFilter = TestUpdatedAPIsCommitFilterConfig(filtersEnabled),
        hasSingleParentFilter = HasSingleParentFilterConfig(filtersEnabled),
    )
}

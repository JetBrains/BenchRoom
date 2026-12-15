package org.jetbrains.research.benchmark.assistant.config

import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ComplexityFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.FullyResolvesIssueFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.HasCodeFileFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.HasTestFileFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueResolvingFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.PRSearchConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.TestUpdatedAPIsFilterConfig
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.NotAlreadyInDatasetFilter
import org.jetbrains.research.benchmark.assistant.vcs.passesFilters
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import kotlin.test.Test
import kotlin.test.assertEquals

class PRSearchConfigTest {

    private val heldPR = dummyPullRequest(number = 1)
    private val freshPR = dummyPullRequest(number = 2)

    private val dataset = DatasetMembership { it == SWETaskBuilder.factory(heldPR.identifier).instanceId }

    @Test
    fun `with every configurable filter disabled a PR the dataset holds is dropped`() = runTest {
        val filters = search(filtersEnabled = false).buildPRFilters(context())

        assertEquals(listOf(freshPR), listOf(heldPR, freshPR).filter { passesFilters(it, filters) })
    }

    @Test
    fun `a PR the dataset holds is dropped before any configurable filter is consulted`() = runTest {
        val filters = search(filtersEnabled = true).buildPRFilters(context())
        val decisions = mutableListOf<Pair<String, Boolean>>()

        passesFilters(heldPR, filters) { filterId, accepted -> decisions += filterId to accepted }

        val dedupFilterId = NotAlreadyInDatasetFilter(dataset, PullRequest::taskInstanceId).filterId
        assertEquals(listOf(dedupFilterId to false), decisions)
    }

    private fun context(dataset: DatasetMembership = this.dataset) = FilterDependencyContext(
        vcs = mockk(relaxed = true),
        patchValidator = mockk(relaxed = true),
        dataset = dataset,
        promptExecutor = mockk(relaxed = true),
    )

    private fun search(filtersEnabled: Boolean) = PRSearchConfig.Search(
        complexityFilter = ComplexityFilterConfig(filtersEnabled, maxFiles = 30),
        hasCodeFileFilter = HasCodeFileFilterConfig(filtersEnabled, fileExtensions = listOf(".kt")),
        hasTestFileFilter = HasTestFileFilterConfig(filtersEnabled, fileExtensions = listOf(".kt")),
        issueResolvingFilter = IssueResolvingFilterConfig(filtersEnabled),
        fullyResolvesIssueFilter = FullyResolvesIssueFilterConfig(filtersEnabled),
        testUpdatedAPIsFilter = TestUpdatedAPIsFilterConfig(filtersEnabled),
    )
}

package org.jetbrains.research.benchmark.assistant.search.stage

import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.statistics.NoopSearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended
import org.jetbrains.research.benchmark.assistant.vcs.repository.DefaultBranchRef
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class SpecificPRSearchStageTest {

    private val repository = Repository(
        name = "repo",
        owner = "owner",
        isArchived = false,
        url = "https://github.com/owner/repo",
        defaultBranchRef = DefaultBranchRef(head = "abc", ref = "main"),
    )

    @Test
    fun `skips a requested PR whose task the dataset already holds`() = runTest {
        val storage = InMemorySearchStageStorage()
        val collected = SWETaskBuilder.factory(PRIdentifier("owner", "repo", 1))
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(SearchItem(collected)), SWETaskBuilder.serializer())

        val stage = SpecificPRSearchStage(
            prService = PullRequestsByNumber,
            prNumbers = listOf(1, 2),
            storage = storage,
            dataset = LocalValidationStorage(storage),
            statsCollector = NoopSearchStatsCollector,
        )

        assertEquals(listOf(2), stage.process(repository).items?.map { it.number })
    }

    private object PullRequestsByNumber : PRService {
        override suspend fun getPRContext(prId: PRIdentifier) = PullRequestExtended(
            number = prId.pullNumber,
            title = "PR ${prId.pullNumber}",
            body = "",
            createdAt = Instant.parse("2024-01-01T00:00:00Z"),
            baseCommit = "abc",
            owner = prId.repoOwner,
            repo = prId.repoName,
            closingIssues = emptyList(),
            commits = emptyList(),
        )

        override suspend fun getPRComments(prId: PRIdentifier): List<Comment> = error("not used")
        override suspend fun getDiffs(prId: PRIdentifier): String = error("not used")
        override suspend fun getFilePatches(prId: PRIdentifier): List<FilePatch> = error("not used")
    }
}

package org.jetbrains.research.benchmark.assistant.search.stage

import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.statistics.InMemorySearchStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.NoopSearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.repository.DefaultBranchRef
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class SpecificCommitSearchStageTest {

    private val repository = Repository(
        name = "repo",
        owner = "owner",
        isArchived = false,
        url = "https://github.com/owner/repo",
        defaultBranchRef = DefaultBranchRef(head = "abc", ref = "main"),
    )

    private fun commit(sha: String, message: String) =
        Commit("sample-owner", "sample-repo", sha, message, Instant.fromEpochMilliseconds(0), emptyList())

    @Test
    fun `keeps only the requested commit, not commits whose message mentions its hash`() = runBlocking {
        val hash = "8348d7fdc78d8b5e7b05574f69a4584072a13f5c"
        val fix = commit(hash, "APP-123 keep parsing")
        val cherryPick = commit("237587ff992755dc04ede4a826b53b8ae0cbeda2", "APP-123 keep parsing\n\n(cherry picked from commit $hash)")
        val commitService = mockk<CommitService> {
            coEvery { getCommits("sample-owner", "sample-repo", hash) } returns listOf(cherryPick, fix)
        }
        val stage = SpecificCommitSearchStage(commitService, listOf(hash), InMemorySearchStageStorage(), dataset = { false }, InMemorySearchStatsCollector())
        val repository = Repository(name = "sample-repo", owner = "sample-owner", isArchived = false, url = "", defaultBranchRef = DefaultBranchRef("master", "refs/heads/master"))

        assertEquals(listOf(fix), stage.process(repository).items)
    }

    @Test
    fun `skips a requested commit whose task the dataset already holds`() = runTest {
        val storage = InMemorySearchStageStorage()
        val collected = SWETaskBuilder.factory(dummyCommit(owner = "owner", repo = "repo", sha = "aaaaaaa0123456789"))
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(SearchItem(collected)), SWETaskBuilder.serializer())

        val stage = SpecificCommitSearchStage(
            commitService = CommitsBySha,
            commitHashes = listOf("aaaaaaa0123456789", "bbbbbbb0123456789"),
            storage = storage,
            dataset = LocalValidationStorage(storage),
            statsCollector = NoopSearchStatsCollector,
        )

        assertEquals(listOf("bbbbbbb0123456789"), stage.process(repository).items?.map { it.sha })
    }

    private object CommitsBySha : CommitService {
        override suspend fun getCommits(owner: String, repo: String, query: String) =
            listOf(dummyCommit(owner = owner, repo = repo, sha = query))

        override suspend fun getFilePatches(commit: Commit): List<FilePatch> = error("not used")
        override suspend fun getDiffs(commit: Commit): String = error("not used")
        override suspend fun isInBranch(commit: Commit, branch: String): Boolean = error("not used")
        override suspend fun getPullRequestsNumbers(commit: Commit): List<Int> = error("not used")
    }
}

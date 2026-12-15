package org.jetbrains.research.benchmark.assistant.vcs.repository

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubRepoService
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.tools.search.common.InvalidCursorException
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import kotlin.time.Duration.Companion.seconds

private typealias files = Map<String, String>

class FakeRepoService(
    val pageLimit: Int = 100,
    override val supportsGraphQL: Boolean = false
) : RepoService {

    companion object {
        val INVALID_CURSOR = SearchCursor("invalid_expired_cursor", 0)
    }

    private val repos = mutableMapOf<FakeRepository, files>()
    private val prItems = mutableMapOf<FakeRepository, FakePaginatedItems<PullRequest>>()
    private val commitItems = mutableMapOf<FakeRepository, FakePaginatedItems<Commit>>()

    override suspend fun hasCommit(
        owner: String,
        repo: String,
        cutoffDate: Instant
    ): Boolean {
        throw NotImplementedError()
    }

    override suspend fun hasMergedIssueResolvingPR(
        owner: String,
        repo: String,
        baseBranch: String,
        cutoffDate: Instant
    ): Boolean {
        throw NotImplementedError()
    }

    override fun listMergedPRs(
        owner: String,
        repo: String,
        cutoffDate: Instant,
        cursor: SearchCursor,
    ): Flow<Pair<PullRequest, SearchCursor>> {
        if (cursor == INVALID_CURSOR) throw InvalidCursorException("INVALID_CURSOR_ARGUMENTS")
        return prItems[FakeRepository(owner, repo)]?.asFlow(cursor.pageCursor, cursor.index) ?: flow { }
    }

    override fun listCommits(
        owner: String,
        repo: String,
        cutoffDate: Instant,
        cursor: SearchCursor,
    ): Flow<Pair<Commit, SearchCursor>> {
        if (cursor == INVALID_CURSOR) throw InvalidCursorException("INVALID_CURSOR_ARGUMENTS")
        return commitItems[FakeRepository(owner, repo)]?.asFlow(cursor.pageCursor, cursor.index) ?: flow { }
    }

    override suspend fun getFileContentAtCommit(
        owner: String,
        repo: String,
        commitSha: String,
        filePath: String
    ): String? {
        return repos[FakeRepository(owner, repo)]?.get(filePath)
    }

    override suspend fun getPathsRecursively(
        repoOwner: String,
        repoName: String,
        sha: String
    ): Set<String> {
        return repos[FakeRepository(repoOwner, repoName)]?.keys ?: emptySet()
    }

    override suspend fun findFilesMatchingPattern(
        repo: Repository,
        pattern: String
    ): List<String> {
        throw NotImplementedError()
    }

    override suspend fun getRepository(owner: String, repo: String): Repository {
        throw NotImplementedError()
    }

    override fun getURLs(
        owner: String,
        repo: String
    ): RepoService.URLs {
        return GitHubRepoService(FakeIssueService()).getURLs(owner, repo)
    }

    fun addFiles(owner: String, repo: String, files: files) {
        repos[FakeRepository(owner, repo)] = files
    }

    fun addCommits(owner: String = "owner", repo: String = "repo", commitsList: List<Commit>) {
        commitItems.getOrPut(FakeRepository(owner, repo)) { FakePaginatedItems(pageLimit) }.add(commitsList)
    }

    fun addPrs(owner: String = "owner", repo: String = "repo", prList: List<PullRequest>) {
        prItems.getOrPut(FakeRepository(owner, repo)) { FakePaginatedItems(pageLimit) }.add(prList)
    }

    fun setCommitError(owner: String = "owner", repo: String = "repo", error: Exception) {
        commitItems.getOrPut(FakeRepository(owner, repo)) { FakePaginatedItems(pageLimit) }.setError(error)
    }

    fun setPRError(owner: String = "owner", repo: String = "repo", error: Exception) {
        prItems.getOrPut(FakeRepository(owner, repo)) { FakePaginatedItems(pageLimit) }.setError(error)
    }
}

internal class FakePaginatedItems<T>(private val pageLimit: Int) {
    private val pages = mutableListOf<MutableList<T>>()
    private var error: Exception? = null

    fun add(items: List<T>) = items.forEach { addItem(it) }

    private fun addItem(item: T) {
        val lastPage = pages.lastOrNull() ?: mutableListOf<T>().also { pages.add(it) }
        if (lastPage.size < pageLimit) {
            lastPage.add(item)
        } else {
            pages.add(mutableListOf(item))
        }
    }

    fun setError(error: Exception) {
        this.error = error
    }

    fun asFlow(afterCursor: String?, startingIndex: Int): Flow<Pair<T, SearchCursor>> = flow {
        val afterCursorInt = afterCursor?.toIntOrNull() ?: -1
        pages.forEachIndexed { pageCursor, page ->
            page.forEachIndexed { itemIndex, item ->
                delay(1.seconds)
                val isOnAlreadyProcessedPage = afterCursorInt > pageCursor
                val isOnFirstProcessedPage = afterCursorInt == pageCursor
                val isBeforeStartingIndex = itemIndex <= startingIndex

                if (isOnAlreadyProcessedPage) return@forEachIndexed
                if (isOnFirstProcessedPage && isBeforeStartingIndex) return@forEachIndexed

                emit(item to SearchCursor(pageCursor.toString(), itemIndex))
            }
        }
        error?.let { throw it }
    }
}

data class FakeRepository(
    val owner: String,
    val repo: String,
)

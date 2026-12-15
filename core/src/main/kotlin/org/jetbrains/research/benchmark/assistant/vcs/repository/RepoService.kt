package org.jetbrains.research.benchmark.assistant.vcs.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import kotlin.time.Instant

interface RepoService {

    val supportsGraphQL: Boolean

    /**
     * Checks whether there is at least one commit in the specified repository
     * after a given cutoff date.
     *
     * @param owner the owner of the repository.
     * @param repo the name of the repository.
     * @param cutoffDate the date after which commits should be considered.
     * @return true if there is at least one commit after the cutoff date, false otherwise.
     */
    suspend fun hasCommit(owner: String, repo: String, cutoffDate: Instant): Boolean

    /**
     * Checks if a repository has any merged pull requests that resolve issues
     * and were created before a given cutoff date.
     *
     * @param owner the owner of the repository.
     * @param repo the name of the repository.
     * @param cutoffDate the date before which merged issue-resolving pull requests should be checked.
     * @return true if at least one merged issue-resolving pull request exists before the cutoff date, false otherwise.
     */
    suspend fun hasMergedIssueResolvingPR(owner: String, repo: String, baseBranch: String, cutoffDate: Instant): Boolean

    /**
     * Retrieves a flow of merged pull requests from a specified repository
     * that were merged after a given cutoff date.
     *
     * @param owner the owner of the repository.
     * @param repo the name of the repository.
     * @param cutoffDate the date after which merged pull requests should be retrieved.
     * @param cursor an optional search cursor for pagination to resume a previous search.
     * @return a flow of pairs containing the pull request details and pagination info.
     */
    fun listMergedPRs(owner: String, repo: String, cutoffDate: Instant, cursor: SearchCursor = SearchCursor.INITIAL): Flow<Pair<PullRequest, SearchCursor>>

    /**
     * Retrieves the content of a specific file at a given commit within a repository.
     *
     * @param owner the owner of the repository.
     * @param name the name of the repository.
     * @param commitSha the SHA of the commit to retrieve the file content from.
     * @param filePath the path to the file within the repository.
     * @return the content of the specified file at the commit, or null if the file does not exist.
     */
    suspend fun getFileContentAtCommit(owner: String, name: String, commitSha: String, filePath: String): String?

    /**
     * Retrieves all paths of files recursively from a specified repository and commit.
     *
     * @param repoOwner the owner of the repository.
     * @param repoName the name of the repository.
     * @param sha the SHA hash of the commit to retrieve paths from.
     * @return a set of file paths found within the specified commit of the repository.
     */
    suspend fun getPathsRecursively(repoOwner: String, repoName: String, sha: String): Set<String>

    /**
     * Retrieves a flow of commits from a specified repository created after the provided cutoff date.
     *
     * @param owner the owner of the repository.
     * @param repo the name of the repository.
     * @param cutoffDate the date after which commits should be retrieved.
     * @param cursor an optional search cursor for pagination to resume a previous search.
     * @return a flow of pairs containing commit details and pagination information.
     */
    fun listCommits(owner: String, repo: String, cutoffDate: Instant, cursor: SearchCursor = SearchCursor.INITIAL): Flow<Pair<Commit, SearchCursor>>

    suspend fun findFilesMatchingPattern(repo: Repository, pattern: String): List<String>

    fun getURLs(owner: String, repo: String): URLs

    suspend fun getRepository(owner: String, repo: String): Repository

    suspend fun readFiles(
        owner: String,
        name: String,
        sha: String,
        paths: Collection<String>,
    ): Map<String, String> = coroutineScope {
        paths
            .map { path -> async { path to getFileContentAtCommit(owner, name, sha, path) } }
            .awaitAll()
            .mapNotNull { (path, content) -> if (!content.isNullOrEmpty()) path to content else null }
            .toMap()
    }

    data class URLs(val http: String, val ssh: String)
}

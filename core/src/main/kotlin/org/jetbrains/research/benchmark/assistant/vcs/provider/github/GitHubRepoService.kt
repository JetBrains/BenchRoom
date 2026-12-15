package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.query.GraphQLQuery
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubListMergedPrsResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubListCommitsResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.toDomainPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.toDomainCommit
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.toDomainRepository
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubRepositoryResponse

class GitHubRepoService(val issueService: IssueService) : RepoService {

    override val supportsGraphQL = true

    val json = Json { ignoreUnknownKeys = true }
    private val logger = LoggerFactory.create(GitHubRepoService::class)

    override suspend fun hasCommit(
        owner: String,
        repo: String,
        cutoffDate: Instant
    ): Boolean {
        val response = fetchJsonFromGitHub<JsonElement>(
            owner = owner,
            repo = repo,
            // Request only 1 item to minimize payload; we only need to know whether any commit exists
            path = "commits?per_page=1&since=$cutoffDate"
        )
        // The response should be a JsonArray
        return when (response) {
            is JsonArray -> response.isNotEmpty()
            else -> false  // it might be an error or empty response
        }
    }

    /**
     * Checks if a repository has any merged pull requests that resolve issues
     * and were created after a given cutoff date.
     *
     * This method retrieves merged pull requests from a GitHub repository, paginates through the results,
     * and identifies if any pull requests are associated with resolving issues and were created after
     * the cutoff date. It returns true as soon as such a pull request is found.
     *
     * @param owner The owner of the GitHub repository.
     * @param repo The name of the GitHub repository.
     * @param cutoffDate The date after which merged pull requests will be considered, represented as an Instant.
     * @return True if at least one merged issue-resolving pull request exists after the cutoff date, false otherwise.
     */
    override suspend fun hasMergedIssueResolvingPR(
        owner: String,
        repo: String,
        baseBranch: String,
        cutoffDate: Instant
    ): Boolean {
        var page = 1

        // Paginate through all merged PRs
        while (true) {
            val filters = listOf(
                "state=closed",
                "base=$baseBranch",
                "sort=created",
                "direction=desc",
                "per_page=100",
                "page=$page"
            )
            val response = fetchJsonFromGitHub<List<GitHubPullRequest>>(
                owner = owner,
                repo = repo,
                path = "pulls?${filters.joinToString("&")}",
            ) ?: return false
            if (response.isEmpty()) return false

            val mergedIssueResolvingPRDetected = response.any {
                it.mergedAt != null && it.resolvesIssueHeuristic() && Instant.parse(it.createdAt) >= cutoffDate
            }

            if (mergedIssueResolvingPRDetected) return true
            if (response.any { Instant.parse(it.createdAt) < cutoffDate }) return false
            page++
        }
    }

    private fun GitHubPullRequest.resolvesIssueHeuristic(): Boolean {
        return issueService.extractResolvingIssueReferences(title + body).isNotEmpty()
    }

    /**
     * Retrieves a list of merged pull requests from a specified GitHub repository filtered by a cutoff date.
     *
     * This method fetches merged pull requests using the GitHub GraphQL API, processes the pagination,
     * and emits each pull request along with the cursor for the next page.
     *
     * @param owner The owner of the GitHub repository.
     * @param repo The name of the GitHub repository.
     * @param cutoffDate The date used to filter pull requests. Only pull requests that were created after this date are included.
     * @param afterCursor An optional cursor string for pagination to resume a previous search.
     * @return A Flow emitting pairs of a PullRequest object and an optional string representing the next page cursor.
     */
    override fun listMergedPRs(
        owner: String,
        repo: String,
        cutoffDate: Instant,
        cursor: SearchCursor,
    ): Flow<Pair<PullRequest, SearchCursor>> = flow {
        var currentCursor: String? = cursor.pageCursor
        var currentStartingIndex: Int = cursor.index

        do {
            val listMergedPRsResponse = graphqlRequest<GitHubListMergedPrsResponse>(
                GraphQLQuery.listMergedPRs(
                    owner = owner,
                    name = repo,
                    afterCursor = currentCursor
                )
            )

            val prList = listMergedPRsResponse.data.repository.pullRequests

            prList.nodes.forEachIndexed { index, it ->
                if (index <= currentStartingIndex) return@forEachIndexed
                val createdAt: Instant = Instant.parse(it.createdAt)
                if (createdAt < cutoffDate) return@flow
                emit(Pair(it.toDomainPullRequest(owner, repo), SearchCursor(currentCursor, index)))
            }
            currentCursor = prList.pageInfo.endCursor
            currentStartingIndex = -1
        } while (prList.pageInfo.hasNextPage)
    }

    /**
     * Retrieves the content of a specified file at a specific commit in a GitHub repository.
     *
     * This method uses the raw.githubusercontent.com URL to fetch the file content directly
     * at the provided commit SHA and file path. If the file does not exist or there is an error
     * during retrieval, the method returns null.
     *
     * @param owner The owner of the GitHub repository.
     * @param name The name of the GitHub repository.
     * @param commitSha The SHA of the commit at which the file content should be retrieved.
     * @param filePath The path to the file within the repository.
     * @return The content of the specified file as a String, or null if the file does not exist
     *         or an error occurs during retrieval.
     */
    override suspend fun getFileContentAtCommit(
        owner: String,
        name: String,
        commitSha: String,
        filePath: String
    ): String {
        // Format the treePath as "$commitSha/$filePath" for raw GitHub content
        val treePath = "$commitSha/$filePath"

        // Use restAPIRequest with useRawGitHub=true to fetch from raw.githubusercontent.com
        val response = fetchNonJsonFromGitHub<String>(
            owner = owner,
            repo = name,
            path = treePath,
            host = GitHubHost.RAW,
        )
        return response
    }

    // Simple envelope for testing purposes
     private suspend fun fetchTreeJson(owner: String, repo: String, path: String): JsonObject? =
        fetchJsonFromGitHub(owner = owner, repo = repo, path = path)

    /**
     * Retrieves all file paths from a Git repository's tree structure recursively starting from a specified commit `sha`.
     *
     * This function makes a REST API call to GitHub to retrieve the repository tree and extracts the paths of files
     * in the repository recursively.
     *
     * @param repoOwner The owner of the target GitHub repository.
     * @param repoName The name of the target GitHub repository.
     * @param sha The commit SHA from which the repository tree is to be retrieved.
     * @return A set of strings representing the paths of all files found in the repository tree.
     */
    override suspend fun getPathsRecursively(
        repoOwner: String,
        repoName: String,
        sha: String
    ): Set<String> {
        // Get the full recursive tree
        val treeObject = fetchTreeJson(
            owner = repoOwner,
            repo = repoName,
            path = "git/trees/$sha?recursive=1"
        )?: return emptySet()
        val treeArray = treeObject["tree"]?.jsonArray ?: JsonArray(emptyList())
        val allPaths = treeArray.mapNotNull { it.jsonObject["path"]?.jsonPrimitive?.content }.toSet()
        return allPaths
    }

    /**
     * Retrieves a list of commits from a specified GitHub repository filtered by a cutoff date.
     *
     * This method fetches commits using the GitHub GraphQL API, processes the pagination,
     * and emits each commit along with the cursor for the next page.
     *
     * @param owner The owner of the GitHub repository.
     * @param repo The name of the GitHub repository.
     * @param cutoffDate The date used to filter commits. Only commits that were created after this date are included.
     * @param afterCursor An optional cursor string for pagination to resume a previous search.
     * @param startingIndex The index to start emitting commits from (used for resuming within a page).
     * @param branch The branch to fetch commits from. If null, fetches from the default branch.
     * @return A Flow emitting pairs of a Commit object and an optional string representing the next page cursor.
     */
    override fun listCommits(
        owner: String,
        repo: String,
        cutoffDate: Instant,
        cursor: SearchCursor,
    ): Flow<Pair<Commit, SearchCursor>> = flow {
        var currentCursor: String? = cursor.pageCursor
        var currentStartingIndex: Int = cursor.index

        do {
            val listCommitsResponse = graphqlRequest<GitHubListCommitsResponse>(
                GraphQLQuery.listCommits(
                    owner = owner,
                    name = repo,
                    afterCursor = currentCursor
                )
            )

            // Get the commit history from either ref or defaultBranchRef
            val commitHistory = listCommitsResponse.data.repository.ref?.target?.history
                ?: listCommitsResponse.data.repository.defaultBranchRef?.target?.history
                ?: return@flow

            commitHistory.nodes.forEachIndexed { index, it ->
                if (index <= currentStartingIndex) return@forEachIndexed
                val committedDate: Instant = Instant.parse(it.committedDate)
                if (committedDate < cutoffDate) return@flow
                emit(Pair(it.toDomainCommit(owner, repo), SearchCursor(currentCursor, index)))
            }
            currentCursor = commitHistory.pageInfo.endCursor
            currentStartingIndex = -1
        } while (commitHistory.pageInfo.hasNextPage)
    }

    override suspend fun findFilesMatchingPattern(repo: Repository, pattern: String): List<String> = throw NotImplementedError()

    override fun getURLs(
        owner: String,
        repo: String
    ) = RepoService.URLs (
        http = "https://github.com/$owner/$repo.git",
        ssh = "git@github.com:$owner/$repo.git"
    )

    override suspend fun getRepository(owner: String, repo: String): Repository {
        val response = graphqlRequest<GitHubRepositoryResponse>(
            GraphQLQuery.getRepository(owner = owner, name = repo)
        )

        return response.data.repository?.toDomainRepository()
            ?: error("Repository $owner/$repo not found")
    }

}

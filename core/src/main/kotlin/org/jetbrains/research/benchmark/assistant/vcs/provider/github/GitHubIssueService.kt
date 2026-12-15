package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.NotFoundException
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubIssueResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubComment

class GitHubIssueService : IssueService {

    private val logger = LoggerFactory.create(this::class)

    val resolvingKeywords = listOf(
        "fix",
        "fixes",
        "fixed",
        "close",
        "closes",
        "closed",
        "resolve",
        "resolves",
        "resolved",
        "resovle",
        "resovles",
        "resovled",
        "solve",
        "Solves",
        "solved",
        "implement",
        "implements",
        "implemented",
        "address",
        "addresses",
        "addressed"
    )

    /**
     * Retrieves the context of a specific GitHub issue, including its details and comments if available.
     *
     * @param owner the owner of the GitHub repository.
     * @param name the name of the GitHub repository.
     * @param issueId the number of the issue to retrieve.
     * @return a [GitHubIssueResponse] containing information about the specified issue, including its metadata,
     *         and comments if the issue has any.
     * @throws IllegalStateException if the issue context is null.
     */
    override suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String,
    ): Issue {
        val issueResponse = fetchJsonFromGitHub<GitHubIssueResponse>(
            owner = owner,
            repo = name,
            path = "issues/$issueId",
        ) ?: throw NotFoundException("Issue not found!")
        var commentsList: List<Comment> = emptyList()

        if (issueResponse.comments > 0){
            commentsList = fetchJsonFromGitHub<List<GitHubComment>>(
                owner = owner,
                repo = name,
                path = "issues/$issueId/comments"
            )?.filter(::isHumanComment)
                ?.map { it.toDomainComment() }
                ?: emptyList()
        }

        return Issue(
            id = issueResponse.number.toString(),
            title = issueResponse.title,
            body = issueResponse.body,
            comments = commentsList,
            tags = issueResponse.labels.map { it.name }.toSet()
        )
    }


    override fun extractResolvingIssueReferences(text: String): Set<String> {
        val result = mutableSetOf<String>()

        val caseInsensitiveIndicator = "(?i)".toRegex()
        val keywordMatcher = resolvingKeywords.joinToString("|")
        val whiteSpaceMatcher = "\\s+".toRegex()
        val numberMatcher = "#(\\d+)".toRegex()
        val githubIssueLinkMatcher = "https://github\\.com/[^/]+/[^/]+/issues/(\\d+)".toRegex()

        val issueNumberMatcher = "(?:$numberMatcher|$githubIssueLinkMatcher)"

        val pattern = "$caseInsensitiveIndicator($keywordMatcher)$whiteSpaceMatcher$issueNumberMatcher".toRegex()
        pattern.findAll(text).forEach { matchResult ->
            // Due to the regex matching pattern, matching a number will have group 2 and a link will have group 3.
            val issueNumber = matchResult.groupValues[2].ifEmpty { matchResult.groupValues[3] }
            result.add(issueNumber)
        }
        return result
    }

    override suspend fun issueExists(owner: String, repo: String, issueId: String): Boolean {
        val result =
            fetchHeadersFromGitHub(
                owner = owner,
                repo = repo,
                path = "issues/$issueId",
                host = GitHubHost.HTML
            )

        result["server-timing"] ?: logger.warning { "Could not detect whether issue $issueId exists: $result"}

        /* This is a really hacky way to check if the issue exists. However, using the standard HTML endpoint is the
        only way to do it for free (no token usage). In addition, pull requests and issues live in the same
        namespace, so if issue #3 does not exist, it will automatically redirect to pull request #3. Even the HTTP
        status will be 200 OK in both cases. For some reason, the redirect also gives 200 instead of some 300 status
        code. This code checks the server-timing header, which gives insights into the loading performance of
        different parts of the layout. By checking whether the issue or PR layout was loaded, we can determine
        whether an issue exists or not. */
        return result["server-timing"]?.any { it.contains("issue_layout-fragment") } ?: false
    }
}

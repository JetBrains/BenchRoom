package org.jetbrains.research.benchmark.assistant.testutils

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/**
 * Shared factory helpers for creating common test data across tests.
 */
object TestDataFactory {
    fun dummySWETask(
        owner: String = "owner",
        repo: String = "repo",
        changeId: String = "1",
        problemContext: SWETask.ProblemContext = SWETask.ProblemContext(
            problemStatement = "",
            hintsText = "",
        ),
        repository: SWETask.Repository = SWETask.Repository(
            owner = owner,
            name = repo,
            commit = "deadbeef",
            version = "1"
        ),
        codeChange: SWETask.CodeChange = SWETask.CodeChange(
            changeId = changeId,
            resolvingIssueIds = listOf("123"),
            codePatch = "patch",
            testPatch = "testPatch",
            createdAt = Instant.parse("2024-01-01T00:00:00Z")
        ),
        tests: SWETask.Tests = SWETask.Tests(
            failToPass = listOf(TestSuite("f")),
            passToPass = emptyList(),
        ),
        unknownEntries: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    ): SWETask = SWETask(
        instanceId = "${owner}_${repo}_$changeId",
        problemContext = problemContext,
        repository = repository,
        codeChange = codeChange,
        tests = tests,
        unknownEntries = unknownEntries
    )

    /**
     * Creates a dummy code change for testing purposes.
     *
     * @param changeId The change ID (default: "1")
     * @param codePatch The code patch content (default: "patch")
     * @param testPatch The test patch content (default: "testPatch")
     * @param createdAt Timestamp when the change was created (default: "2024-01-01T00:00:00Z")
     * @param resolvingIssueIds List of issue IDs resolved by this change (default: listOf("123"))
     * @param isCommit Whether this change is a commit (default: null)
     * @return A [SWETask.CodeChange] instance with the specified parameters
     */
    fun dummyCodeChange(
        changeId: String = "1",
        codePatch: String = "patch",
        testPatch: String = "testPatch",
        createdAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        resolvingIssueIds: List<String>? = listOf("123"),
        isCommit: Boolean? = null
    ): SWETask.CodeChange = SWETask.CodeChange(
        changeId = changeId,
        codePatch = codePatch,
        testPatch = testPatch,
        createdAt = createdAt,
        resolvingIssueIds = resolvingIssueIds,
        isCommit = isCommit
    )

    /**
     * Creates a dummy issue for testing purposes.
     *
     * @param id The issue number (default: "42")
     * @param title The issue title (default: "Test issue {id}")
     * @param body The issue description (default: "Test issue {id} body")
     * @param commentsList List of comments on the issue (default: empty)
     * @param tags List of tags/labels on the issue (default: listOf("Bug"))
     * @return An [Issue] instance with the specified parameters
     */
    fun dummyIssue(
        id: String = "42",
        title: String = "Test issue $id",
        body: String = "Test issue $id body",
        commentsList: List<Comment> = emptyList(),
        tags: Set<String> = setOf("Bug")
    ): Issue = Issue(
        id = id,
        title = title,
        body = body,
        comments = commentsList,
        tags = tags
    )

    fun dummyPullRequest(
        owner: String = "owner",
        repo: String = "repo",
        number: Int = 1,
    ): PullRequest = PullRequest(
        owner = owner,
        repo = repo,
        number = number,
        title = "Test PR $number",
        body = "Test PR $number body",
        mergedAt = "2024-01-01T00:00:00Z",
        createdAt = "2024-01-01T00:00:00Z",
        author = listOf("user$number"),
        url = "https://github.com/$owner/$repo/pull/$number",
        closingIssuesReferences = 0,
        commits = emptyList(),
    )

    fun dummyCommit(
        owner: String = "owner",
        repo: String = "repo",
        sha: String = "abcdef0123456789",
    ): Commit = Commit(
        repoOwner = owner,
        repoName = repo,
        sha = sha,
        message = "Commit $sha",
        committedDate = Instant.parse("2024-01-01T00:00:00Z"),
        parentHashes = listOf("parent_sha"),
    )

}
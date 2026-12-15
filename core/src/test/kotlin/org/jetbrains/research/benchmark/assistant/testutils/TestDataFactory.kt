package org.jetbrains.research.benchmark.assistant.testutils

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryCredentialType
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.CodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.RepositoryBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit

import org.jetbrains.research.benchmark.assistant.vcs.repository.DefaultBranchRef
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended

/**
 * Shared factory helpers for creating common test data across tests.
 */
object TestDataFactory {
    /**
     * Creates a dummy repository instance for testing purposes.
     *
     * @param name The name of the repository (default: "repo1")
     * @param owner The owner of the repository (default: "org")
     * @param starCount Number of stars (default: 100)
     * @param isArchived Whether the repository is archived (default: false)
     * @param url The repository URL (default: generated from owner/name)
     * @param description The repository description (default: generated from name)
     * @param defaultBranch The default branch name (default: "main")
     * @param baseCommit The base commit of default branch (default: generated from branch name)

     * @return A [Repository] instance with the specified parameters
     */
    fun dummyRepository(
        name: String = "repo1",
        owner: String = "org",
        starCount: Int = 100,
        isArchived: Boolean = false,
        url: String = "https://github.com/$owner/$name",
        description: String = "$name description",
        defaultBranch: String = "main",
        baseCommit: String = "$defaultBranch-branch-oid-1",
    ): Repository = Repository(
        name = name,
        owner = owner,
        stargazerCount = starCount,
        isArchived = isArchived,
        url = url,
        description = description,
        defaultBranchRef = DefaultBranchRef(defaultBranch, baseCommit),
    )

    /**
     * Creates a dummy pull request instance for testing purposes.
     *
     * @param number The PR number (default: 1)
     * @param autoClosesIssue Whether PR auto-closes a single issue (default: false)
     * @param autoClosesIssues Number of issues auto-closed by PR (if it closes any) (default: 0)
     * @param title The PR title (default: "Test PR {number}")
     * @param body The PR body text (default: "Test PR {number} body")
     * @param owner The repository owner (default: "testOwner")
     * @param repo The repository name (default: "testRepo")
     * @param mergedAt Timestamp when PR was merged (default: "2024-01-01T00:00:00Z")
     * @param createdAt Timestamp when PR was created (default: "2024-01-01T00:00:00Z")
     * @param author Username of PR author (default: "user{number}")
     * @param commits List of commits in the PR (default: empty)
     * @return A [PullRequest] instance with the specified parameters
     */
    fun dummyPullRequest(
        number: Int = 1,
        autoClosesIssue: Boolean = false,
        autoClosesIssues: Int = 0,
        title: String = "Test PR $number",
        body: String = "Test PR $number body",
        owner: String = "owner",
        repo: String = "repo",
        mergedAt: String = "2024-01-01T00:00:00Z",
        createdAt: String = "2024-01-01T00:00:00Z",
        author: String = "user$number",
        commits: List<Commit> = emptyList()
    ): PullRequest = PullRequest(
        owner = owner,
        repo = repo,
        number = number,
        title = title,
        body = body,
        mergedAt = mergedAt,
        createdAt = createdAt,
        author = listOf(author),
        url = "https://github.com/$owner/$repo/pull/$number",
        closingIssuesReferences = if (autoClosesIssue) 1 else autoClosesIssues,
        commits = commits
    )

    /**
     * Creates a dummy SWE task instance for testing purposes.
     *
     * @param owner The repository owner (default: "owner")
     * @param repo The repository name (default: "repo")
     * @param changeId The PR/commit number (default: "1")
     * @param problemContext The problem context (default: empty)
     * @param repository The repository information (default: generated)
     * @param codeChange The code change information (default: generated)
     * @param tests The test suites (default: one fail-to-pass test)
     * @param unknownEntries Unknown JSON entries (default: empty)
     * @return A [SWETask] instance with the specified parameters
     */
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
     * Creates a dummy pull request context for testing purposes.
     *
     * @param owner The repository owner (default: "owner")
     * @param repo The repository name (default: "repo")
     * @param number The PR number (default: 1)
     * @param title The PR title (default: "PR title")
     * @param body The PR description (default: "PR body")
     * @param createdAt Timestamp when the PR was created (default: "2023-01-01T00:00:00Z")
     * @param baseCommit The base commit hash/oid (default: "base_commit")
     * @param closingIssues List of issues closed by this PR (default: empty)
     * @param commits List of commits in the PR with (createdAt, message) (default: single "initial commit")
     * @return A [PullRequestExtended] instance with the specified parameters
     */
    fun dummyPullRequestContext(
        owner: String = "owner",
        repo: String = "repo",
        number: Int = 1,
        title: String = "PR title",
        body: String = "PR body",
        createdAt: Instant = Instant.parse("2023-01-01T00:00:00Z"),
        baseCommit: String = "base_commit",
        closingIssues: List<String> = emptyList(),
        commits: List<Commit> = listOf(dummyCommit())
    ): PullRequestExtended = PullRequestExtended(
        number = number,
        title = title,
        body = body,
        createdAt = createdAt,
        baseCommit = baseCommit,
        closingIssues = closingIssues,
        commits = commits,
        owner = owner,
        repo = repo,
    )


    /**
     * Creates a dummy issue context for testing purposes.
     *
     * @param id The issue number (default: 42)
     * @param title The issue title (default: "Test issue {number}")
     * @param body The issue description (default: "Test issue {number} body")
     * @param commentsList List of comments on the issue (default: empty)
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


    /**
     * Creates a dummy comment for testing purposes.
     *
     * @param body The comment text content
     * @param updatedAt Timestamp when the comment was last updated (default: "2023-12-31T22:30:00Z")
     * @return A [Comment] instance with the specified parameters
     */
    fun dummyComment(
        body: String,
        updatedAt: Instant = Instant.parse("2023-12-31T22:30:00Z"),
    ): Comment = Comment(
        updatedAt = updatedAt,
        body = body,
    )

    fun dummyTaskBuilder(
        repoName: String = "repo",
        owner: String = "owner",
        changeId: String = "14",
        repository: RepositoryBuilder = dummyRepositoryBuilder(owner, repoName),
        pullRequest: CodeChangeBuilder = dummyCodeChangeBuilder(changeId),
        problemContext: SWETask.ProblemContext = SWETask.ProblemContext("Problem", "Hint"),
        tests: SWETask.Tests? = null
    ) = SWETaskBuilder(
        repoName = repoName,
        owner = owner,
        changeId = changeId,
        repository = repository,
        codeChange = pullRequest,
        problemContext = problemContext,
        tests = tests
    )

    fun dummyRepositoryBuilder(
        name: String = "repo",
        owner: String = "owner",
        commit: String? = "hash",
        version: String = "1.0.0",
        url: String? = "https://github.com/$owner/$name",
        httpUrl: String? = "https://github.com/$owner/$name",
        sshUrl: String? = "git@github.com:$owner/$name.git",
        environment: Environment? = null
    ) = RepositoryBuilder(
        owner = owner,
        name = name,
        commit = commit,
        version = version,
        url = url,
        httpUrl = httpUrl,
        sshUrl = sshUrl,
        environment = environment
    )

    fun dummyCodeChangeBuilder(
        changeId: String = "1",
        codePatch: String? = "patch",
        testPatch: String? = "testPatch",
        createdAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        resolvingIssueIds: List<String> = listOf("1"),
        isCommit: Boolean = false,
    ) = CodeChangeBuilder(
        changeId = changeId,
        codePatch = codePatch,
        testPatch = testPatch,
        createdAt = createdAt,
        resolvingIssueIds = resolvingIssueIds,
        isCommit = isCommit
    )

    fun dummyCommit(
        owner: String = "owner",
        repo: String = "repo",
        sha: String = "sha",
        message: String = "Commit Message",
        committedDate: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        parentHashes: List<String> = listOf("parent_sha")
    ) = Commit(
        repoOwner = owner,
        repoName = repo,
        sha = sha,
        message = message,
        committedDate = committedDate,
        parentHashes = parentHashes
    )

    fun dummyAcceptedOutcome(
        taskInstanceId: String = "owner_repo-1",
        validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
        tests: SWETask.Tests = SWETask.Tests(listOf(TestSuite("FailingTest", "mvn test -Dtest=FailingTest")), emptyList()),
        environment: Environment = Environment(dockerFileContent = "FROM ubuntu:22.04", imageUrl = "registry/owner_repo-1"),
    ) = ExecutionValidationMemoryStatus.Accepted(
        taskInstanceId = taskInstanceId,
        validationStrategy = validationStrategy,
        tests = tests,
        environment = environment,
    )

    fun dummyExecutionValidationConfig(
        cloneMethod: CloneMethod = CloneMethod.HTTP,
        validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
    ) = ExecutionValidationConfig(
        cloneMethod = cloneMethod,
        validationStrategy = validationStrategy,
        imageSaver = ImageSavingConfig(
            registryConfig = DockerRegistryConfig("registry", "repository", DockerRegistryCredentialType.GAR),
            tag = "tag",
        ),
        maxRepairAttempts = 3,
    )

    val testFilePatch = FilePatch(
        newPath = "src/test/Test.kt",
        diff = "diff",
    )

    val codeFilePatch = FilePatch(
        newPath = "src/main/Main.kt",
        diff = "diff",
    )
}
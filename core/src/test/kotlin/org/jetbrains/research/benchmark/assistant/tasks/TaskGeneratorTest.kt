package org.jetbrains.research.benchmark.assistant.tasks

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.HeuristicPatchClassifier
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.PatchClassifier
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.TaskBuilderFactory
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.commit.FakeCommitService
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueId
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.search.FakeSearchService
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TaskGeneratorTest {

    private val fakeRepoService = FakeRepoService()
    private val mockPrService = mockk<PRService>(relaxed = true)
    private val fakeIssueService = FakeIssueService(IssueSystemId.GITHUB)
    private val fakeCommitService = FakeCommitService()

    private val dummyIssue = TestDataFactory.dummyIssue(
        title = "Issue Title",
        body = "Issue body mentions and other details.",
        commentsList = listOf(TestDataFactory.dummyComment("Issue discussion hint"))
    )

    private val pomXmlFile = "pom.xml" to
            """
                <project>
                    <groupId>owner</groupId>
                    <artifactId>name</artifactId>
                    <version>1.0.0</version>
                </project>
            """.trimIndent()

    private val pomXmlFileWithVersion123 = "pom.xml" to
            """
                <project>
                    <groupId>owner</groupId>
                    <artifactId>name</artifactId>
                    <version>1.2.3</version>
                </project>
            """.trimIndent()

    private val codePatch = """
        diff --git a/src/main/kotlin/example/Example.kt b/src/main/kotlin/example/Example.kt
            index 1234567..abcdefg 100644
            --- a/src/main/kotlin/example/Example.kt
            +++ b/src/main/kotlin/example/Example.kt
            @@ -1,5 +1,5 @@
             package example

            -class Example {
            +class ExampleRenamed {
                 // Some code
             }

    """.trimIndent()

    private val testPatch = """
        diff --git a/src/test/kotlin/example/TestExample.kt b/src/test/kotlin/example/TestExample.kt
            index 7654321..gfedcba 100644
            --- a/src/test/kotlin/example/TestExample.kt
            +++ b/src/test/kotlin/example/TestExample.kt
            @@ -1,3 +1,4 @@
             package example

             // This is a test file file
            +// With a new comment

    """.trimIndent()

    private val diff = codePatch + "\n" + testPatch

    @Test
    fun `generateTask populates simple builder fields correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator()
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        val builder = taskGenerator.generateTaskFrom(prId)
        assertEquals("owner", builder.owner)
        assertEquals("owner", builder.repository.owner)
        assertEquals("repo", builder.repoName)
        assertEquals("repo", builder.repository.name)
        assertEquals("123", builder.changeId)
        assertEquals("123", builder.codeChange.changeId)
        assertEquals("owner_repo-123", builder.instanceId)
        assertNotNull(builder.codeChange.isCommit)
        assertFalse(builder.codeChange.isCommit!!)
    }

    @Test
    fun `generateTask populates base commit field correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(prService = mockPrService,)
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        coEvery { mockPrService.getPRContext(prId) } returns
                TestDataFactory.dummyPullRequestContext(baseCommit = "base_sha")

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals("base_sha", builder.repository.commit)
    }

    @Test
    fun `generateTask populates version field correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(repoService = fakeRepoService,)
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        fakeRepoService.addFiles("owner", "repo", mapOf(pomXmlFileWithVersion123))

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals("1.2.3", builder.repository.version)
    }

    @Test
    fun `generateTask populates both url fields correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(
            repoService = FakeRepoService(),
            prService = mockPrService,
        )
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals("https://github.com/owner/repo.git", builder.repository.httpUrl)
        assertEquals("git@github.com:owner/repo.git", builder.repository.sshUrl)
    }

    @Test
    fun `generateTask populates patches correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(
            prService = mockPrService,
            patchClassifier = HeuristicPatchClassifier
        )
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        coEvery { mockPrService.getDiffs(prId) } returns diff

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals(codePatch, builder.codeChange.codePatch)
        assertEquals(testPatch, builder.codeChange.testPatch)
    }

    @Test
    fun `generateTask populates createdAt correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(prService = mockPrService,)
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        val createdAt = Instant.parse("2024-01-01T00:00:00Z")
        coEvery { mockPrService.getPRContext(prId) } returns
                TestDataFactory.dummyPullRequestContext(createdAt = createdAt)

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals(createdAt, builder.codeChange.createdAt)
    }

    @Test
    fun `generateTask populates resolvedIssues correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(
            prService = mockPrService,
            issueService = fakeIssueService,
        )
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        coEvery { mockPrService.getPRContext(prId) } returns
                TestDataFactory.dummyPullRequestContext(closingIssues = listOf("42"),)
        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = dummyIssue
        )

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals(listOf("42"), builder.codeChange.resolvingIssueIds)
    }

    @Test
    fun `generateTask populates problemContext fields correctly for PR`() = runTest {
        val taskGenerator = createTaskGenerator(
            prService = mockPrService,
            issueService = fakeIssueService,
        )
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        val issue = TestDataFactory.dummyIssue(
            commentsList = listOf(TestDataFactory.dummyComment("Issue discussion hint")),
            tags = setOf("bug")
        )
        coEvery { mockPrService.getPRContext(prId) } returns
                TestDataFactory.dummyPullRequestContext(closingIssues = listOf("42"),)

        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = issue
        )

        val builder = taskGenerator.generateTaskFrom(prId)

        assertTrue(builder.problemContext!!.problemStatement.contains(issue.title))
        assertTrue(builder.problemContext!!.hintsText!!.contains(issue.comments.first().body))
        assertEquals(setOf("bug"), builder.problemContext!!.tags)
    }


    @Test
    fun `generateTask populates problem statement if issue is not referenced with PRs closingIssues`() = runTest {
        val taskGenerator = createTaskGenerator(
            prService = mockPrService,
            issueService = fakeIssueService
        )

        val prContext = TestDataFactory.dummyPullRequestContext(
            number = 123,
            body = "Fix #42",
            closingIssues = emptyList()
        )
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        coEvery { mockPrService.getPRContext(prId)} returns prContext

        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = dummyIssue
        )

        val builder = taskGenerator.generateTaskFrom(prId)

        assertTrue(
            builder.problemContext!!.problemStatement.contains(dummyIssue.title),
            "problemStatement should contain issue title when issue is not in closingIssues"
        )
    }

    @Test
    fun `generateTask returns null version when no ProjectMetadataProvider matches PR`() = runTest {
        val taskGenerator = createTaskGenerator(repoService = fakeRepoService)
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        fakeRepoService.addFiles("owner", "repo", mapOf())
        val builder = taskGenerator.generateTaskFrom(prId)
        assertNull(builder.repository.version)
    }

    @Test
    fun `generateTask does not get read all files when configured not to get version for PR`() = runTest {
        val mockRepoService = mockk<RepoService>(relaxed = true)
        val taskGenerator = createTaskGenerator(repoService = mockRepoService, fetchVersion = false)
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)

        taskGenerator.generateTaskFrom(prId)

        coVerify(exactly = 0) { mockRepoService.getPathsRecursively(any(), any(), any()) }
    }

    @Test
    fun `generateTask populates simple builder fields correctly for commit`() = runTest {
        val taskGenerator = createTaskGenerator()
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", sha = "0b015c8f980581e838cf8ec6621632d6e1586a9b")
        val builder = taskGenerator.generateTaskFrom(commit)
        assertEquals("owner", builder.owner)
        assertEquals("owner", builder.repository.owner)
        assertEquals("repo", builder.repoName)
        assertEquals("repo", builder.repository.name)
        assertEquals("0b015c8", builder.changeId)
        assertEquals("0b015c8", builder.codeChange.changeId)
        assertEquals("owner_repo-0b015c8", builder.instanceId)
        assertNotNull(builder.codeChange.isCommit)
        assertTrue(builder.codeChange.isCommit!!)
    }

    @Test
    fun `generateTask populates base commit field correctly for commit`() = runTest {
        val commit = TestDataFactory.dummyCommit(
            owner = "owner",
            repo = "repo",
            sha = "4a6e286",
            parentHashes = listOf("523d9d2")
        )
        val taskGenerator = createTaskGenerator(
            commitService = FakeCommitService()
        )

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals("523d9d2", builder.repository.commit)
    }

    @Test
    fun `generateTask populates version field correctly for commit`() = runTest {
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", sha = "4a6e286")
        val taskGenerator = createTaskGenerator(
            commitService = FakeCommitService(),
            repoService = fakeRepoService
        )
        fakeRepoService.addFiles("owner", "repo", mapOf(pomXmlFileWithVersion123))

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals("1.2.3", builder.repository.version)
    }

    @Test
    fun `generateTask populates both url fields correctly for commit`() = runTest {
        val taskGenerator = createTaskGenerator(
            repoService = FakeRepoService(),
        )
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", sha = "4a6e286")

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals("https://github.com/owner/repo.git", builder.repository.httpUrl)
        assertEquals("git@github.com:owner/repo.git", builder.repository.sshUrl)
    }

    @Test
    fun `generateTask populates patches correctly for commit`() = runTest {
        val taskGenerator = createTaskGenerator(
            commitService = fakeCommitService,
            patchClassifier = HeuristicPatchClassifier
        )
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", sha = "4a6e286")
        fakeCommitService.setDiffs(commit, diff)

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals(codePatch, builder.codeChange.codePatch)
        assertEquals(testPatch, builder.codeChange.testPatch)
    }

    @Test
    fun `generateTask populates createdAt correctly for commit`() = runTest {
        val taskGenerator = createTaskGenerator()
        val createdAt = Instant.parse("2024-01-01T00:00:00Z")
        val commit = TestDataFactory.dummyCommit(committedDate = createdAt)

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals(createdAt, builder.codeChange.createdAt)
    }

    @Test
    fun `generateTask populates resolvedIssues correctly for commit`() = runTest {
        val taskGenerator = createTaskGenerator(issueService = fakeIssueService)
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", message = "Fix #42")
        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = dummyIssue
        )

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals(listOf("42"), builder.codeChange.resolvingIssueIds)
    }

    @Test
    fun `generateTask skips failing issues and returns successful ones for PR`() = runTest {
        val taskGenerator = createTaskGenerator(
            prService = mockPrService,
            issueService = fakeIssueService,
        )
        val prId = PRIdentifier(repoOwner = "owner", repoName = "repo", pullNumber = 123)
        coEvery { mockPrService.getPRContext(prId) } returns
                TestDataFactory.dummyPullRequestContext(closingIssues = listOf("42", "99"))
        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = dummyIssue
        )

        val builder = taskGenerator.generateTaskFrom(prId)

        assertEquals(listOf("42"), builder.codeChange.resolvingIssueIds)
    }

    @Test
    fun `generateTask skips failing issues and returns successful ones for commit`() = runTest {
        val taskGenerator = createTaskGenerator(issueService = fakeIssueService)
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", message = "Fix #42 and #99")
        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = dummyIssue
        )

        val builder = taskGenerator.generateTaskFrom(commit)

        assertEquals(listOf("42"), builder.codeChange.resolvingIssueIds)
    }

    @Test
    fun `generateTask populates problemContext fields correctly for commit`() = runTest {
        val taskGenerator = createTaskGenerator(issueService = fakeIssueService,)
        val issue = TestDataFactory.dummyIssue(
            commentsList = listOf(TestDataFactory.dummyComment("Issue discussion hint")),
            tags = setOf("bug")
        )
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", message = "Fix #42")

        fakeIssueService.addIssue(
            issueId = FakeIssueId("owner", "repo", "42"),
            issue = issue
        )

        val builder = taskGenerator.generateTaskFrom(commit)

        assertTrue(
            builder.problemContext!!.problemStatement.contains(issue.title),
            "problemStatement should contain issue title for commit"
        )
        assertTrue(
            builder.problemContext!!.hintsText!!.contains(issue.comments.first().body),
            "hintsText should contain issue comment body for commit"
        )
        assertEquals(setOf("bug"), builder.problemContext!!.tags)
    }

    @Test
    fun `generateTask returns unknown version when no ProjectMetadataProvider matches commit`() = runTest {
        val taskGenerator = createTaskGenerator(
            repoService = fakeRepoService,
            commitService = fakeCommitService
        )
        val commit = TestDataFactory.dummyCommit(owner = "owner", repo = "repo", sha = "4a6e286")
        fakeRepoService.addFiles("owner", "repo", mapOf())

        val builder = taskGenerator.generateTaskFrom(commit)
        assertNull(builder.repository.version)
    }

    @Test
    fun `generateTask does not get read all files when configured not to get version for commit`() = runTest {
        val mockRepoService = mockk<RepoService>(relaxed = true)
        val taskGenerator = createTaskGenerator(repoService = mockRepoService, fetchVersion = false)
        val commit = TestDataFactory.dummyCommit()

        taskGenerator.generateTaskFrom(commit)

        coVerify(exactly = 0) { mockRepoService.getPathsRecursively(any(), any(), any()) }
    }


    fun createTaskGenerator(
        taskBuilderFactory: TaskBuilderFactory = SWETaskBuilder.factory,
        repoService: RepoService = mockk(relaxed = true),
        prService: PRService = mockk(relaxed = true),
        issueService: FakeIssueService = mockk(relaxed = true),
        commitService: CommitService = mockk(relaxed = true),
        patchClassifier: PatchClassifier = HeuristicPatchClassifier,
        fetchVersion: Boolean = true
    ) = TaskGeneratorImpl(
        taskBuilderFactory = taskBuilderFactory,
        vcs = VersionControlServices(
            searchService = FakeSearchService(),
            repoService = repoService,
            prService = prService,
            issueService = issueService,
            commitService = commitService,
        ),
        patchClassifier = patchClassifier,
        fetchVersion = fetchVersion
    )

}

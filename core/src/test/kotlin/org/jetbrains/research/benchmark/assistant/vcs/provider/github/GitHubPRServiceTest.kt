package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import io.mockk.coEvery
import io.mockk.spyk
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.util.getGitHubToken
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubComment
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitHubPRServiceTest {
    private val testSparkPr500Identifier = PRIdentifier(repoOwner = "JetBrains-Research", repoName = "TestSpark", pullNumber = 500)
    private val testSparkPr486Identifier = PRIdentifier(repoOwner = "JetBrains-Research", repoName = "TestSpark", pullNumber = 486)

    @Test
    fun `test getPRComments`() = runTest() {
        // Build a synthetic comment list that the private method will return
        val regularComments = listOf(
            GitHubComment(
                createdAt = "2024-01-01T00:00:00Z",
                updatedAt = "2024-01-01T00:10:00Z",
                body = "Looks good",
                user = GitHubComment.User(login = "alice", type = "User"),
                performedViaGitHubApp = null
            ),
            GitHubComment(
                createdAt = "2024-01-01T00:00:00Z",
                updatedAt = "2024-01-01T00:10:00Z",
                body = "Implementing feature, bot auto check is required",
                user = GitHubComment.User(login = "bob", type = "User"),
                performedViaGitHubApp = null
            ),
        )
        val botComments = listOf(
            // User is Bot type
            GitHubComment(
                createdAt = "2024-01-01T01:00:00Z",
                updatedAt = "2024-01-01T01:10:00Z",
                body = "Automated check",
                user = GitHubComment.User(login = "simple_login", type = "Bot"),
                performedViaGitHubApp = null
            ),
            // Login contains bot
            GitHubComment(
                createdAt = "2024-01-02T00:00:00Z",
                updatedAt = "2024-01-02T00:10:00Z",
                body = "report",
                user = GitHubComment.User(login = "dependabot", type = "User"),
                performedViaGitHubApp = null
            ),
            // Performed via app
            GitHubComment(
                createdAt = "2024-01-03T00:00:00Z",
                updatedAt = "2024-01-03T00:10:00Z",
                body = "status",
                user = GitHubComment.User(login = "bob", type = "User"),
                performedViaGitHubApp = GitHubComment.AppInfo(name = "some-app")
            ),
            // Known bot login list
            GitHubComment(
                createdAt = "2024-01-04T00:00:00Z",
                updatedAt = "2024-01-04T00:10:00Z",
                body = "coverage",
                user = GitHubComment.User(login = "codecov-commenter", type = "User"),
                performedViaGitHubApp = null
            )
        )

        val comments = regularComments + botComments

        // Mocking private method, since mocking of the FetchFromJsonGithub<T> is not possible
        val service = spyk(GitHubPRService(""), recordPrivateCalls = true)
        coEvery { service["fetchJsonComments"]("", "", "issues/1/comments") } returns comments

        val filtered = service.getPRComments(PRIdentifier(repoOwner = "", repoName = "", pullNumber = 1))

        // only the first comment should survive
        regularComments.map { it.toDomainComment() }.forEach { assertContains(filtered, it) }
        botComments.map { it.toDomainComment() }.forEach {
            assertFalse(filtered.contains(it), "Bot comments should be filtered out")
        }
        assertEquals(2, filtered.size)
    }

    @Tag("external")
    @Test
    fun `getPRContext gets correct PR from public repo`() = runTest {
        val prService = GitHubPRService(getGitHubToken())
        val pr = prService.getPRContext(testSparkPr500Identifier)
        assertEquals(testSparkPr500Identifier.repoName, pr.repo)
        assertEquals(testSparkPr500Identifier.pullNumber, pr.number)
        assertEquals("[#501] Add `equals` and `hashCode` implementations to PSI class wrappers", pr.title)
        assertTrue(pr.body.contains("When the PromptManager gets interestingPsiClasses (here)"), "PR body should be correct")
        assertEquals(Instant.parse("2025-07-29T16:02:20Z"), pr.createdAt)
        assertEquals("91534cc67a3de8e5bdd896ed612698d1e2e587f7", pr.baseCommit)
        assertEquals(1, pr.closingIssues.size)
        assertEquals(4, pr.commits.size)
    }

    @Tag("external")
    @Test
    fun `getPRContext uses the parent of a squash commit as base`() = runTest {
        val pr = GitHubPRService(getGitHubToken()).getPRContext(PRIdentifier("apache", "maven", 13537))
        // baseRefOid is 7cf86471f294b33daa288ae8d0b3d7c991744d3e, 107 commits older than the squash commit's parent
        assertEquals("c51f383fdf568ef060692faf2f6b422ba61a5a27", pr.baseCommit)
    }

    @Tag("external")
    @Test
    fun `getPRContext uses the commit below all rebased commits as base`() = runTest {
        val pr = GitHubPRService(getGitHubToken()).getPRContext(PRIdentifier("apache", "maven", 13919))
        // baseRefOid is 847220ea466118a32ace1a6d3cfa33f9b5beac90
        assertEquals("a95c0160d52447d9a199b405386f16832faff0b3", pr.baseCommit)
    }

    @Tag("external")
    @Test
    fun `getPRContext keeps baseRefOid for a merge-commit PR`() = runTest {
        val pr = GitHubPRService(getGitHubToken()).getPRContext(PRIdentifier("spring-projects", "spring-boot", 52618))
        assertEquals("4b3ea9f9a25e6394b14d4500ad911120f20829b1", pr.baseCommit)
    }

    @Tag("external")
    @Test
    fun `getPRComments gets comments from public repo`() = runTest {
        val prService = GitHubPRService(getGitHubToken())
        val comments = prService.getPRComments(testSparkPr486Identifier)
        assertEquals(1, comments.size)
        assertTrue(comments.first().body.contains("- Updated the gradle version"))
        assertEquals(Instant.parse("2025-05-06T15:43:53Z"), comments.first().updatedAt)
    }


    @Tag("external")
    @Test
    fun `getDiffs gets diffs from public repo`() = runTest {
        val prService = GitHubPRService(getGitHubToken())
        val diffs = prService.getDiffs(testSparkPr500Identifier)
        val expectedChangedFile = "org/jetbrains/research/testspark/java/JavaPsiClassWrapper.kt"
        assertTrue(
            diffs.contains(expectedChangedFile),
            "Expected diff to contain $expectedChangedFile but got: $diffs"
        )
    }

}

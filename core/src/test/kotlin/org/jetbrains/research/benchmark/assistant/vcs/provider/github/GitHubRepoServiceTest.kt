package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import io.mockk.every
import io.mockk.spyk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoVisibility
import org.junit.jupiter.api.Test
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.tools.search.common.InvalidCursorException
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.YouTrackIssueService
import org.junit.jupiter.api.Assertions.assertFalse
import kotlin.time.Duration.Companion.days
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

class GitHubRepoServiceTest {
    private val repoService: RepoService = GitHubRepoService(YouTrackIssueService("https://youtrack.example.invalid"))
    @Test
    fun `test getPathsRecursively parses tree correctly`() = runTest {
        val treeJson = buildJsonObject {
            put("tree", buildJsonArray {
                add(buildJsonObject { put("path", JsonPrimitive("a.txt")) })
                add(buildJsonObject { put("path", JsonPrimitive("b/c.kt")) })
                add(buildJsonObject { put("not/a/path", JsonPrimitive("d.kt")) })
            })
        }

        // Mocking private method, since mocking of the FetchFromJsonGithub<T> is not possible
        val service = spyk(GitHubRepoService(FakeIssueService(IssueSystemId.GITHUB)), recordPrivateCalls = true)
        every { service["fetchTreeJson"]("", "", "git/trees/sha?recursive=1") } returns treeJson


        val result = service.getPathsRecursively("", "", "sha")
        assert(result == setOf("a.txt", "b/c.kt"))
    }

    @Test
    @Tag("external")
    fun `listMergedPRs returns empty when cutoff is in the future`() = runTest {
        val cutoff = Clock.System.now().plus(duration = 7.days)
        val results = repoService.listMergedPRs("JetBrains-Research", "TestSpark", cutoff).toList()
        assertTrue(results.isEmpty(), "Expected no PRs when cutoff is later than any PR's createdAt")
    }

    @Test
    @Tag("external")
    fun `listMergedPRs only includes PRs created on or after cutoff`() = runTest {
        val cutoff = Instant.parse("2000-01-01T00:00:00Z")
        val results = repoService.listMergedPRs("JetBrains-Research", "TestSpark", cutoff).toList()
        assertTrue(results.isNotEmpty(), "Expected some PRs to be returned with an old cutoff")

        // Verify all emitted PRs satisfy createdAt >= cutoff
        results.forEach { (pr, _) ->
            val createdAt = Instant.parse(pr.createdAt)
            assertTrue(createdAt >= cutoff, "PR #${pr.number} violates cutoff: ${createdAt} < ${cutoff}")
        }
    }

    @Test
    @Tag("external")
    fun `listCommits returns empty when cutoff is in the future`() = runTest {
        val cutoff = Clock.System.now().plus(duration = 7.days)
        val results = repoService.listCommits("JetBrains-Research", "TestSpark", cutoff).toList()
        assertTrue(results.isEmpty(), "Expected no commits when cutoff is later than any commit's committedDate")
    }

    @Test
    @Tag("external")
    fun `listCommits returns expected commits`() = runTest {
        val cutoff = Instant.parse("2025-09-01T00:00:00Z")
        val results = repoService.listCommits("JetBrains-Research", "TestSpark", cutoff).toList()

        val expectedHashes = listOf(
            "7a09f12d624aec75af7b2a4b6634d4770a73ad86",
            "91534cc67a3de8e5bdd896ed612698d1e2e587f7"
        )

        assertTrue(expectedHashes.all { hash -> results.any { it.first.sha == hash } }, "Expected ${expectedHashes.joinToString()} to be in results")
    }

    @Test
    @Tag("external")
    fun `listCommits only includes commits created on or after cutoff`() = runTest {
        val cutoff = Instant.parse("2026-01-01T00:00:00Z")
        val results = repoService.listCommits("JetBrains-Research", "TestSpark", cutoff).toList()
        assertTrue(results.isNotEmpty(), "Expected some commits to be returned with an old cutoff")

        // Verify all emitted commits satisfy committedDate >= cutoff
        results.forEach { (commit, _) ->
            assertTrue(commit.committedDate >= cutoff, "Commit ${commit.sha} violates cutoff: ${commit.committedDate} < ${cutoff}")
        }
    }

    @Test
    @Tag("external")
    fun `getRepository returns apache dubbo repository`() = runTest {
        val repo = repoService.getRepository("apache", "dubbo")
        assertEquals("dubbo", repo.name)
    }

    @Test
    @Tag("external")
    fun `getRepository returns PUBLIC visibility for apache dubbo`() = runTest {
        val repo = repoService.getRepository("apache", "dubbo")
        assertEquals(RepoVisibility.PUBLIC, repo.visibility)
    }


    @Test
    @Tag("external")
    fun `getRepository reports the GraphQL error for a missing repository`() = runTest {
        // GitHub answers with 200, null data and a NOT_FOUND entry in errors, the same shape as a FORBIDDEN response
        val exception = assertThrows<IllegalStateException> {
            repoService.getRepository("JetBrains-Research", "this-repository-does-not-exist-0f3a9c")
        }
        assertContains(exception.message.orEmpty(), "NOT_FOUND")
    }

    @Test
    @Tag("external")
    fun `hasCommit is true for testSpark since 2024`() = runTest {
        assertTrue(repoService.hasCommit("JetBrains-Research", "TestSpark", Instant.parse("2024-01-01T00:00:00Z")))
    }

    @Test
    @Tag("external")
    fun `hasCommit is false for testSpark since next week`() = runTest {
        val cutoff = Clock.System.now().plus(duration = 7.days)
        assertFalse(repoService.hasCommit("JetBrains-Research", "TestSpark", cutoff))
    }

    @Test
    @Tag("external")
    fun `hasMergedIssueResolvingPR is true for testSpark since 2024`() = runTest {
        assertTrue(repoService.hasMergedIssueResolvingPR("JetBrains-Research", "TestSpark", "development", Instant.parse("2024-01-01T00:00:00Z")))
    }

    @Test
    @Tag("external")
    fun `hasMergedIssueResolvingPR is false for testSpark since next week`() = runTest {
        val cutoff = Clock.System.now().plus(duration = 7.days)
        assertFalse(repoService.hasMergedIssueResolvingPR("JetBrains-Research", "TestSpark", "development", cutoff))
    }

    @Test
    @Tag("external")
    fun `getFileContentAtCommit returns correct content`() = runTest {
        val content = repoService.getFileContentAtCommit("JetBrains-Research", "TestSpark", "7a09f12d624aec75af7b2a4b6634d4770a73ad86", "README.md")
        assertNotNull(content)
        assertTrue(content.startsWith("# TestSpark"))
    }

    @Test
    @Tag("external")
    fun `getPathsRecursively returns correct file`() = runTest {
        val paths = repoService.getPathsRecursively("JetBrains-Research", "TestSpark", "7a09f12d624aec75af7b2a4b6634d4770a73ad86")
        assertTrue(paths.contains("src/main/resources/properties/evosuite/EvoSuiteDefaults.properties"))
        assertTrue(paths.contains("README.md"))
    }

    @Test
    @Tag("external")
    fun `listMergedPRs throws InvalidCursorException when cursor is invalid`() = runTest {
        val invalidCursor = SearchCursor("invalid_cursor_xyz", 0)
        val cutoff = Instant.parse("2000-01-01T00:00:00Z")
        assertThrows<InvalidCursorException> {
            repoService.listMergedPRs("JetBrains-Research", "TestSpark", cutoff, invalidCursor).toList()
        }
    }

    @Test
    @Tag("external")
    fun `listCommits throws InvalidCursorException when cursor is invalid`() = runTest {
        val invalidCursor = SearchCursor("invalid_cursor_xyz", 0)
        val cutoff = Instant.parse("2000-01-01T00:00:00Z")
        assertThrows<InvalidCursorException> {
            repoService.listCommits("JetBrains-Research", "TestSpark", cutoff, invalidCursor).toList()
        }
    }
}

package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Execution(ExecutionMode.CONCURRENT)
class GitHubIssueServiceTest {

    val service = GitHubIssueService()

    @Test
    fun `extractResolvingIssueReferences extracts nothing upon empty string`() {
        assertEquals(emptySet(),service.extractResolvingIssueReferences(""))
    }

    @Test
    fun `extractResolvingIssueReferences extracts nothing upon single number`() {
        assertEquals(emptySet(), service.extractResolvingIssueReferences("736"))
    }

    @Test
    fun `extractResolvingIssueReferences extracts nothing upon issue reference without keyword`() {
        assertEquals(emptySet(), service.extractResolvingIssueReferences("#736"))
    }

    @Test
    fun `extractResolvingIssueReferences extracts nothing upon issue reference with non-keyword`() {
        assertEquals(emptySet(), service.extractResolvingIssueReferences("This issue is not related: #736"))
    }

    @Test
    fun `extractResolvingIssueReferences extracts issue reference with keyword`() {
        assertEquals(setOf("736"), service.extractResolvingIssueReferences("fix #736"))
    }

    @Test
    fun `extractResolvingIssueReferences extracts issue reference with keyword later in text`() {
        assertEquals(setOf("736"), service.extractResolvingIssueReferences("this fix #736"))
    }

    @Test
    fun `extractResolvingIssueReferences extracts issue reference with other keyword`() {
        assertEquals(setOf("736"), service.extractResolvingIssueReferences("resolve #736"))
    }

    @Test
    fun `extractResolvingIssueReferences is case insensitive`() {
        assertEquals(setOf("736"), service.extractResolvingIssueReferences("Fix #736"))
    }

    @Test
    fun `extractResolvingIssueReferences finds multiple issue references`() {
        assertEquals(
            setOf("736", "123"),
            service.extractResolvingIssueReferences("fix #736 and fix #123")
        )
    }

    @Test
    fun `extractResolvingIssueReferences works with github urls as well`() {
        assertEquals(
            setOf("789"),
            service.extractResolvingIssueReferences("fix https://github.com/owner/repo/issues/789")
        )
    }

    @Test
    @Tag("external")
    fun `issueExists returns false when issue does not exist`() = runTest {
        assertEquals(false, service.issueExists("apache", "dubbo", "11781"))
    }

    @Test
    @Tag("external")
    fun `issueExists returns true when issue exists`() = runTest {
        assertEquals(true, service.issueExists("apache", "dubbo", "11767"))
    }

    @Test
    @Tag("external")
    fun `getIssue returns correct issue`() = runTest {
        val issue = service.getIssue("apache", "dubbo", "11767")
        assertEquals("11767", issue.id)
        assertEquals("Dubbo service auth failed", issue.title)
        assertTrue(issue.body.contains("### Steps to reproduce this issue"))
        assertEquals("Related with org/apache/dubbo/common/URLStrParser.java:294", issue.comments.first().body)
        assertEquals(setOf("type/bug"), issue.tags)
    }

    @Test
    @Tag("external")
    fun `extractExistingResolvingIssueReferences returns only existing issues`() = runTest {
        // 11767 exists, 11781 does not exist in apache/dubbo
        val text = "Fix #11767 and fix #11781"
        val expected = setOf("11767")
        val actual = service.extractExistingResolvingIssueReferences(text, "apache", "dubbo")
        assertEquals(expected, actual)
    }

}
package org.jetbrains.research.benchmark.assistant.vcs.provider.jira

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.util.getGitHubToken
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubPRService
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.YouTrackIssueService
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Covers the Jira issue support against real data: the issue
 * https://issues.apache.org/jira/browse/FINERACT-2786 and the merged pull request
 * https://github.com/apache/fineract/pull/6331 that fixes it.
 *
 * Apache Fineract is the case the Jira issue system exists for, and it works the way any
 * separate issue tracker does: the code lives on GitHub while the issues live on Jira, so GitHub
 * knows of no linked issue at all. The only way to connect a change to its issue is to find
 * issue-key-shaped patterns in the pull request text and look each one up — which is what these
 * tests exercise end to end.
 */
@Tag("external")
class JiraIssueServiceRemoteTest {

    private val service = JiraIssueService(APACHE_JIRA_URL)
    private val prService = GitHubPRService(getGitHubToken())
    private val prIdentifier = PRIdentifier(repoOwner = "apache", repoName = "fineract", pullNumber = 6331)

    @Test
    fun `issue exists`() = runTest {
        assertTrue(service.issueExists("apache", "fineract", ISSUE_KEY))
    }

    @Test
    fun `misspelled project does not exist`() = runTest {
        assertFalse(service.issueExists("apache", "fineract", "FINERACTT-2786"))
    }

    @Test
    fun `can collect issue title, body and tags`() = runTest {
        val issue = service.getIssue(owner = "apache", name = "fineract", issueId = ISSUE_KEY)

        assertEquals(ISSUE_KEY, issue.id)
        assertEquals(
            "EmailMessage.pendingEmail() throws NullPointerException on /v1/email CREATE due to " +
                "hardcoded null emailCampaign",
            issue.title
        )
        assertTrue(issue.body.startsWith("What is broken"), "Unexpected issue body: ${issue.body}")
        assertContains(issue.body, "passing emailCampaign as a hardcoded null")
        assertEquals(setOf("Bug"), issue.tags)
    }

    @Test
    fun `can collect issue without comments`() = runTest {
        assertEquals(
            emptyList(),
            service.getIssue(owner = "apache", name = "fineract", issueId = ISSUE_KEY).comments
        )
    }

    /**
     * [Issue.id] is the key Jira reports, not the string it was asked for. Reference extraction
     * relies on that: it uppercases what it finds so one issue written two ways stays one issue,
     * which only holds if the fetched issue agrees on the canonical form.
     */
    @Test
    fun `issue id is the canonical key rather than the string looked up`() = runTest {
        assertEquals(ISSUE_KEY, service.getIssue("apache", "fineract", "fineract-2786").id)
    }

    /**
     * The premise of the whole pattern search: the issue this pull request fixes does not live on
     * GitHub, so GitHub reports no closing issue for it and the Jira keys in the text are the only
     * link there is.
     *
     * It also guards a hazard, which is why it asserts on a third party's data. `TaskGenerator`
     * unions `closingIssues` into the same list it feeds to [JiraIssueService.getIssue], and
     * `IssueResolvingFilter` accepts a pull request on `closingIssuesReferences` alone without
     * consulting Jira. Were GitHub to start reporting one here, GitHub issue numbers would reach
     * a Jira lookup that cannot resolve them.
     */
    @Test
    fun `github contributes no closing issue, so every reference comes from Jira`() = runTest {
        assertEquals(emptyList(), pullRequest().closingIssues)
    }

    @Test
    fun `resolving issue reference is extracted from the pull request title`() = runTest {
        val pr = pullRequest()

        assertEquals("FINERACT-2786: Fix NullPointerException on /v1/email CREATE", pr.title)
        assertEquals(setOf(ISSUE_KEY), service.extractResolvingIssueReferences(pr.title))
    }

    @Test
    fun `resolving issue references are extracted from the browse link and the mention in the body`() = runTest {
        val pr = pullRequest()

        assertContains(pr.body, "https://issues.apache.org/jira/browse/$ISSUE_KEY")
        assertEquals(
            setOf(ISSUE_KEY, RELATED_ISSUE_KEY),
            service.extractResolvingIssueReferences(pr.body)
        )
    }

    @Test
    fun `resolving issue reference is extracted from the pull request commit messages`() = runTest {
        val commitMessages = pullRequest().commits.map { it.message }

        assertTrue(commitMessages.isNotEmpty(), "Expected the pull request to have commits")
        assertEquals(
            setOf(ISSUE_KEY),
            service.extractResolvingIssueReferences(commitMessages.joinToString("\n"))
        )
    }

    /**
     * The text is combined exactly the way `IssueResolvingFilter` and `FullyResolvesIssueFilter`
     * combine it, so this is the reference resolution the pipeline itself performs for this pull
     * request. Both keys survive the existence check: keyword-less matching cannot tell the issue
     * a pull request fixes from one its description merely mentions, the same trade-off
     * [YouTrackIssueService] makes.
     */
    @Test
    fun `pull request resolves the existing Jira issues it references`() = runTest {
        val pr = pullRequest()
        val combinedText = (listOf(pr.title, pr.body) + pr.commits.map { it.message }).joinToString("\n")

        assertEquals(
            setOf(ISSUE_KEY, RELATED_ISSUE_KEY),
            service.extractExistingResolvingIssueReferences(combinedText, pr.owner, pr.repo)
        )
    }

    /**
     * Everything the pipeline needs for a task is reachable from the pull request text alone: the
     * references found there resolve to real Jira issues that can then be fetched.
     */
    @Test
    fun `issues referenced by the pull request can be fetched from Jira`() = runTest {
        val pr = pullRequest()
        val combinedText = (listOf(pr.title, pr.body) + pr.commits.map { it.message }).joinToString("\n")
        val references = service.extractExistingResolvingIssueReferences(combinedText, pr.owner, pr.repo)

        val issues = references.map { service.getIssue(pr.owner, pr.repo, it) }

        assertEquals(references, issues.map { it.id }.toSet())
        assertContains(
            issues.single { it.id == RELATED_ISSUE_KEY }.title,
            "EmailDataValidator validates against ScheduledEmailConstants"
        )
    }

    private suspend fun pullRequest(): PullRequestExtended = prService.getPRContext(prIdentifier)

    companion object {
        private const val ISSUE_KEY = "FINERACT-2786"

        /** Mentioned in the pull request body as a separate, related bug; it exists in Jira too. */
        private const val RELATED_ISSUE_KEY = "FINERACT-2785"
    }
}

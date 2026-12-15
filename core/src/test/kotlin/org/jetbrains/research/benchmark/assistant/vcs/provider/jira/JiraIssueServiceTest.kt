package org.jetbrains.research.benchmark.assistant.vcs.provider.jira

import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JiraIssueServiceTest {

    val service = JiraIssueService(APACHE_JIRA_URL)

    @Test
    fun `can detect standalone issue reference`() = runTest {
        assertEquals(setOf("HADOOP-19000"), service.extractResolvingIssueReferences("HADOOP-19000"))
    }

    @Test
    fun `can detect issue reference in text`() = runTest {
        assertEquals(
            setOf("HADOOP-19000"),
            service.extractResolvingIssueReferences("HADOOP-19000. Raise NoSuchBucketException")
        )
    }

    @Test
    fun `can detect issue reference in brackets`() = runTest {
        assertEquals(
            setOf("KAFKA-1234"),
            service.extractResolvingIssueReferences("[KAFKA-1234] Fix the consumer")
        )
    }

    @Test
    fun `can detect multiple issue references`() = runTest {
        assertEquals(
            setOf("HADOOP-19000", "HDFS-16509"),
            service.extractResolvingIssueReferences("Resolves HADOOP-19000, HDFS-16509")
        )
    }

    @Test
    fun `can detect issue reference in browse url`() = runTest {
        assertEquals(
            setOf("HADOOP-19000"),
            service.extractResolvingIssueReferences("See https://issues.apache.org/jira/browse/HADOOP-19000")
        )
    }

    @Test
    fun `can detect issue references in branch name`() = runTest {
        assertEquals(
            setOf("HADOOP-19000"),
            service.extractResolvingIssueReferences("stevel/feat/hadoop-19000-unknown-bucket")
        )
    }

    @Test
    fun `can detect project key containing a digit`() = runTest {
        assertEquals(setOf("LOG4J2-1234"), service.extractResolvingIssueReferences("Fixes LOG4J2-1234"))
    }

    @Test
    fun `does not detect a reference inside a longer word`() = runTest {
        assertEquals(emptySet(), service.extractResolvingIssueReferences("notanissuekeyatall-8"))
    }

    @Test
    fun `does not detect a date as a reference`() = runTest {
        assertEquals(emptySet(), service.extractResolvingIssueReferences("2026-01-15"))
    }

    @Test
    fun `does not detect a dependency version as a reference`() = runTest {
        // `hadoop-3` is a real issue, so a truncated match would survive the issueExists filter.
        assertEquals(
            emptySet(),
            service.extractResolvingIssueReferences("Bump hadoop-3.3.6 to hadoop-3.4.0")
        )
        assertEquals(emptySet(), service.extractResolvingIssueReferences("upgrade log4j-2.17.1"))
        assertEquals(emptySet(), service.extractResolvingIssueReferences("spark-3.5.0 and hive-4.0.0"))
    }

    @Test
    fun `counts one issue once when the casing differs between mentions`() = runTest {
        assertEquals(
            setOf("FINERACT-2786"),
            service.extractResolvingIssueReferences("FINERACT-2786. Fix it\n\nBranch: feature/fineract-2786-fix")
        )
    }

    @Test
    fun `can parse timestamp with an offset without a colon`() {
        assertEquals(
            Instant.parse("2023-12-01T15:29:01.588Z"),
            parseJiraTimestamp("2023-12-01T16:29:01.588+0100")
        )
    }

    @Test
    fun `can parse timestamp with an ISO offset`() {
        assertEquals(
            Instant.parse("2023-12-01T15:29:01.588Z"),
            parseJiraTimestamp("2023-12-01T15:29:01.588+00:00")
        )
    }

    @Test
    fun `can parse timestamp without fractional seconds`() {
        assertEquals(
            Instant.parse("2023-12-01T15:29:01Z"),
            parseJiraTimestamp("2023-12-01T15:29:01Z")
        )
    }

    @Test
    @Tag("external")
    fun `issue number does not exist returns false`() = runTest {
        assertFalse(service.issueExists("apache", "hadoop", "HADOOP-99999999"))
    }

    /**
     * FINERACT-2315 is why the rendered copy is used at all: its description is a Markdown report
     * pasted into Jira and then colour-macroed line by line, so the stored copy is more markup
     * than prose — and the description is what becomes a task's problem statement.
     */
    @Test
    @Tag("external")
    fun `colour-macroed description arrives as readable text`() = runTest {
        val body = service.getIssue(owner = "apache", name = "fineract", issueId = "FINERACT-2315").body

        assertFalse(body.contains("{color"), "colour macro survived:\n$body")
        assertEquals(emptyList(), Regex("<[a-zA-Z/][^>]*>").findAll(body).map { it.value }.toList())
        assertTrue(body.startsWith("# SMS Campaign Reports API Returns 500 Internal Server Error"))
        assertContains(body, "- API Endpoint: `/fineract-provider/api/v1/sms/{id}/messageByStatus`")
    }

    @Test
    @Tag("external")
    fun `can collect issue comments`() = runTest {
        val issue = service.getIssue(owner = "apache", name = "hadoop", issueId = "HADOOP-19000")

        assertTrue(issue.comments.isNotEmpty())
        assertEquals(Instant.parse("2023-12-01T15:34:04.177Z"), issue.comments.first().updatedAt)
        assertTrue(issue.comments.first().body.startsWith("replicate by trying to list a bucket"))
    }

    @Test
    @Tag("external")
    fun `extractExistingResolvingIssueReferences returns only existing issues`() = runTest {
        val text = "Resolves HADOOP-19000 and HADOOP-99999999"
        assertEquals(
            setOf("HADOOP-19000"),
            service.extractExistingResolvingIssueReferences(text, "apache", "hadoop")
        )
    }
}

const val APACHE_JIRA_URL = "https://issues.apache.org/jira/"

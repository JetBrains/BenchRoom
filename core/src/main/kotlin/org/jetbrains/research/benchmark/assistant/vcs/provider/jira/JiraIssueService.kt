package org.jetbrains.research.benchmark.assistant.vcs.provider.jira

import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.util.getJiraTokenOrNull
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.NotFoundException
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.jira.response.JiraIssueExistsResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.jira.response.JiraIssueResponse

/**
 * Reads issues from a Jira instance through its REST API v2.
 *
 * @param instanceUrl base URL of the Jira instance, for example `https://issues.apache.org/jira/`.
 * @param token the Jira token, null to read the instance anonymously.
 */
class JiraIssueService(
    private val instanceUrl: String,
    private val token: String? = getJiraTokenOrNull(),
) : IssueService {

    private val requestedFields = listOf("summary", "description", "issuetype", "labels", "comment")

    override suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String,
    ): Issue {
        val response = fetchJsonFromJira<JiraIssueResponse>(
            instanceUrl = instanceUrl,
            path = "issue/$issueId",
            fields = requestedFields,
            expand = "renderedFields",
            token = token,
        )
        val fields = response.fields ?: throw NotFoundException("Issue $issueId not found on $instanceUrl!")
        val rendered = response.renderedFields

        // Bodies come from the rendered copy, timestamps from the stored one, paired by position:
        // Jira returns the two lists in the same order, and the rendered dates are display strings.
        val renderedComments = rendered?.comment?.comments.orEmpty()
        val comments = fields.comment?.comments.orEmpty().mapIndexed { index, comment ->
            Comment(
                preferRendered(renderedComments.getOrNull(index)?.body, comment.body),
                parseJiraTimestamp(comment.updated ?: comment.created),
            )
        }

        return Issue(
            id = response.key ?: issueId,
            title = fields.summary ?: "",
            body = preferRendered(rendered?.description, fields.description),
            comments = comments,
            tags = setOfNotNull(fields.issuetype?.name) + fields.labels,
        )
    }

    /**
     * Jira issue keys are unambiguous enough to be matched on their own, so — unlike on GitHub — no
     * resolving keyword is required. That is what makes the widespread `PROJECT-123. Summary` commit
     * convention work.
     *
     * Two things that convention does not survive on its own:
     *
     * A dotted version suffix has to be rejected, or a dependency bump — which these projects are
     * full of — reads as a key. `hadoop-3.3.6` would truncate to `hadoop-3`, and because `HADOOP-3`
     * is a real 2006 issue it passes [issueExists] and becomes the task's problem statement.
     *
     * Keys are reported uppercase, the form Jira canonicalises to. Lookups are case-insensitive, so
     * a branch-derived `fineract-2786` and a `FINERACT-2786` in the message are one issue; left as
     * found they would be counted, fetched and described twice.
     *
     * Tokens shaped like a key but owned by no project — `UTF-8` — still match here, and are dropped
     * by [issueExists] in [extractExistingResolvingIssueReferences]. A bare `hadoop-3` with no
     * version suffix is indistinguishable from a key without a list of the instance's projects, so
     * it still gets through.
     */
    override fun extractResolvingIssueReferences(text: String): Set<String> {
        val regex = Regex("(?<![A-Za-z0-9_])[A-Za-z][A-Za-z0-9_]{0,9}-\\d+(?!\\.\\d)")
        return regex.findAll(text).map { it.value.uppercase() }.toSet()
    }

    override suspend fun issueExists(
        owner: String,
        repo: String,
        issueId: String
    ): Boolean {
        val response = fetchJsonFromJira<JiraIssueExistsResponse>(
            instanceUrl = instanceUrl,
            path = "issue/$issueId",
            // Any always-present field keeps the response small; only the top-level key is read.
            fields = listOf("summary"),
            token = token,
        )
        return response.key != null
    }
}

/**
 * Jira reports timestamps as `2026-01-15T12:34:56.789+0000`, whose offset lacks the colon that
 * ISO-8601 parsers expect, so the accepted offset forms are spelled out explicitly.
 */
private val jiraTimestampFormat: DateTimeFormatter = DateTimeFormatterBuilder()
    .appendPattern("yyyy-MM-dd'T'HH:mm:ss")
    .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
    .appendPattern("[XXX][XX][X]")
    .toFormatter()

internal fun parseJiraTimestamp(raw: String): Instant =
    Instant.fromEpochMilliseconds(OffsetDateTime.parse(raw, jiraTimestampFormat).toInstant().toEpochMilli())

/**
 * Jira text, cleaned. Prefers [rendered], falling back to [stored] when the instance sent no
 * rendered copy of that field.
 */
private fun preferRendered(rendered: String?, stored: String?): String =
    rendered?.takeIf { it.isNotBlank() }?.let(::jiraHtmlToText) ?: stored ?: ""

private val htmlTag = Regex("<[^>]+>")
private val leftoverColourMacro = Regex("""\{color(?::[^}]*)?\}""")
private val threeOrMoreNewlines = Regex("\n{3,}")
private val trailingSpaces = Regex("[ \t]+\n")

private val htmlEntities = mapOf(
    "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'",
    "&nbsp;" to " ", "&mdash;" to "—", "&ndash;" to "–", "&hellip;" to "…",
    // Ampersand last, so a doubly-escaped entity is not decoded twice.
    "&amp;" to "&",
)

/**
 * Turns a Jira-rendered HTML field into readable text.
 *
 * The REST API offers no plain-text form: `fields` returns the instance's own markup dialect and
 * `renderedFields` returns HTML. Going through the HTML is what makes this tractable — Jira parses
 * its wiki grammar for us, so colour macros, monospace and escaped braces all arrive as ordinary
 * markup rather than as a second grammar to reimplement. Reports pasted in as Markdown, which is
 * most of them, survive with their headings and fences intact.
 */
internal fun jiraHtmlToText(html: String): String {
    var text = html
    text = text.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
    text = text.replace(Regex("</(?:p|div|h[1-6]|tr|li)>", RegexOption.IGNORE_CASE), "\n")
    text = text.replace(Regex("<li[^>]*>", RegexOption.IGNORE_CASE), "- ")
    // Jira wraps `{code}`/`{noformat}` blocks in <pre>; fence them so code stays recognisable.
    text = text.replace(Regex("</?pre[^>]*>", RegexOption.IGNORE_CASE), "\n```\n")
    text = text.replace(Regex("</?(?:tt|code)[^>]*>", RegexOption.IGNORE_CASE), "`")
    text = htmlTag.replace(text, "")
    htmlEntities.forEach { (entity, character) -> text = text.replace(entity, character) }
    // `{}` is what an escaped asterisk leaves behind, and an unbalanced colour macro is one Jira
    // could not render either, so it reaches us verbatim.
    text = text.replace("{}", "")
    text = leftoverColourMacro.replace(text, "")
    text = trailingSpaces.replace(text, "\n")
    return threeOrMoreNewlines.replace(text, "\n\n").trim()
}

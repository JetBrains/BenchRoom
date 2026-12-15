package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response.YouTrackIssueComment
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response.YouTrackIssueExistsResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response.YouTrackIssueResponse

class YouTrackIssueService(private val baseUrl: String) : IssueService {

    override suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String,
    ): Issue {
        val youtrackIssue = fetchJsonFromYoutrack<YouTrackIssueResponse>(
            baseUrl = baseUrl,
            path = "issues/$issueId",
            fields = listOf("id", "summary", "description", "customFields(name,value(name))"),
        )

        val youtrackIssueComments = fetchJsonFromYoutrack<List<YouTrackIssueComment>>(
            baseUrl = baseUrl,
            path = "issues/$issueId/comments",
            fields = listOf("text", "created", "updated")
        )

        val commentsList = youtrackIssueComments.map {
            val updated: Long = it.updated ?: it.created
            val updatedDateTime = Instant.fromEpochMilliseconds(updated)
            Comment(it.text, updatedDateTime)
        }

        val tags = setOfNotNull(
            youtrackIssue.customFields
                .firstOrNull { it.name == "Type" }
                ?.value
        )

        return Issue(
            id = issueId,
            title = youtrackIssue.summary,
            body = youtrackIssue.description ?: "",
            comments = commentsList,
            tags = tags
        )
    }

    override fun extractResolvingIssueReferences(text: String): Set<String> {
        val regex = Regex("[A-Za-z]{1,10}-\\d+")
        return regex.findAll(text).map { it.value }.filter { !it.startsWith("MR-") }.toSet()
    }

    override suspend fun issueExists(
        owner: String,
        repo: String,
        issueId: String
    ): Boolean {
        val response = fetchJsonFromYoutrack<YouTrackIssueExistsResponse>(baseUrl, "issues/$issueId")
        return response.id != null
    }
}
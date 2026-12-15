package org.jetbrains.research.benchmark.assistant.vcs.provider.jira.response

import kotlinx.serialization.Serializable

@Serializable
internal data class JiraIssueResponse(
    val key: String? = null,
    val fields: Fields? = null,
    val renderedFields: RenderedFields? = null,
) {
    /**
     * The same fields as [Fields], rendered by Jira to HTML. Text is plain [String] here
     * whatever dialect the instance stores it in, so no [JiraTextSerializer] is needed.
     *
     * Only the text is usable: the timestamps come back formatted for display (`01/Dec/23 15:29`),
     * so [Fields] stays the source for those.
     */
    @Serializable
    data class RenderedFields(
        val description: String? = null,
        val comment: RenderedCommentPage? = null,
    )

    @Serializable
    data class RenderedCommentPage(
        val comments: List<RenderedComment> = emptyList(),
    )

    @Serializable
    data class RenderedComment(
        val body: String? = null,
    )

    @Serializable
    data class Fields(
        val summary: String? = null,
        @Serializable(with = JiraTextSerializer::class)
        val description: String? = null,
        val issuetype: IssueType? = null,
        val labels: List<String> = emptyList(),
        val comment: CommentPage? = null,
    )

    @Serializable
    data class IssueType(
        val name: String? = null,
    )

    @Serializable
    data class CommentPage(
        val comments: List<Comment> = emptyList(),
    )

    @Serializable
    data class Comment(
        @Serializable(with = JiraTextSerializer::class)
        val body: String? = null,
        val created: String,
        val updated: String? = null,
    )
}

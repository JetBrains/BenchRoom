package org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended
import kotlin.time.Instant

class ClassicalProblemContextGenerator : ProblemContextGenerator {

    private val logger = LoggerFactory.create(ClassicalProblemContextGenerator::class)

    override suspend fun generateProblemContext(
        prExtended: PullRequestExtended,
        prComments: List<Comment>,
        resolvedIssues: List<Issue>
    ): SWETask.ProblemContext {
        return generateProblemContextInternal(
            cutoffDate = prExtended.firstCommitDate,
            additionalComments = prComments,
            resolvedIssues = resolvedIssues,
            fallbackProblemStatement = "${prExtended.title}\n${prExtended.body}".trim()
        )
    }

    override suspend fun generateProblemContext(
        commit: Commit,
        resolvedIssues: List<Issue>
    ): SWETask.ProblemContext {
        return generateProblemContextInternal(
            cutoffDate = commit.committedDate,
            additionalComments = emptyList(),
            resolvedIssues = resolvedIssues,
            fallbackProblemStatement = commit.message
        )
    }

    private fun generateProblemContextInternal(
        cutoffDate: Instant,
        additionalComments: List<Comment>,
        resolvedIssues: List<Issue>,
        fallbackProblemStatement: String = ""
    ): SWETask.ProblemContext {
        val problemStatement = if (resolvedIssues.isEmpty()) {
            fallbackProblemStatement
        } else {
            resolvedIssues.joinToString("\n") { issue -> issue.createProblemStatement() }
        }
        logger.debug { "(Non-AI) Problem statement: $problemStatement" }

        val filteredIssueComments = resolvedIssues.flatMap { it.comments }.filter {
            it.updatedAt < cutoffDate
        }.map { it.body }
        val filteredAdditionalComments = additionalComments.filter {
            it.updatedAt < cutoffDate
        }.map { it.body }
        val hintText = (filteredIssueComments + filteredAdditionalComments)
            .filter { it.isNotBlank() }
            .joinToString("\n")

        logger.debug { "(Non-AI) Hint text: $hintText" }

        val tags = resolvedIssues.flatMap { it.tags }.toSet()

        return SWETask.ProblemContext(problemStatement, hintText, tags)
    }

}

private fun Issue.createProblemStatement(): String =
    stripIssueReferences(title) + "\n" + stripIssueReferences(body)



/**
 * Remove  (1) Markdown <!-- … --> blocks and
 *         (2) “closes|fixes|resolves #<num>” fragments that match
 *             one of the supplied issue numbers.
 *
 * @param raw       The original Markdown-ish text.
 * @param issueNumbers  Issue numbers *as strings* (e.g. setOf("42","1234")).
 */
private fun stripIssueReferences(raw: String, issueNumbers: List<String> = emptyList()): String {
    val mdComment = Regex("(?s)<!--.*?-->")
    val issueRef = Regex(
        """(?ix)
            \b(close|closes|closed|fix|fixes|fixed|resolve|resolves|resolved)\b
            [\s:]*
            \#(\d+)\b
        """.trimIndent()
    )

    // Step 1: Remove Markdown comments
    val withoutMdComments = mdComment.replace(raw, "")

    // Step 2: Remove matching issue references
    val withoutIssueRefs = issueRef.replace(withoutMdComments) { match ->
        val num = match.groupValues[2]  // second capture group is (\d+)
        if (issueNumbers.isEmpty() || num in issueNumbers) "" else match.value
    }

    // Step 3: Tidy up leftover whitespace and punctuation
    val normalised = withoutIssueRefs
        .replace(Regex("[ \\t]{2,}"), " ")
        .replace(Regex("\\s+([.,;:])"), "$1")
        .trim()

    return normalised
}
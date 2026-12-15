package org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext

import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended

interface ProblemContextGenerator {

    /**
     * Executes the process to generate a `ProblemContext` for a task instance by analyzing the given pull request context,
     * pull request comments, and related resolved issues. It interacts with an agent to refine
     * the problem statement and hints text using AI-based processing and returns the result.
     *
     * @param prExtended Contextual information about the pull request, including metadata such as commit details and issue references.
     * @param prComments A list of comments associated with the pull request.
     * @param resolvedIssues A list of issues that are resolved and relevant to the context.
     * @return A `ProblemContext` object containing the processed data, including the problem statement and hints text.
     */
    suspend fun generateProblemContext(
        prExtended: PullRequestExtended,
        prComments: List<Comment>,
        resolvedIssues: List<Issue>
    ) : SWETask.ProblemContext

    suspend fun generateProblemContext(
        commit: Commit,
        resolvedIssues: List<Issue>
    ) : SWETask.ProblemContext



}
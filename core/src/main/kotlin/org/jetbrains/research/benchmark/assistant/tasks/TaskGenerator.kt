package org.jetbrains.research.benchmark.assistant.tasks

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.ExtractedPatches
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.PatchClassifier
import org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext.ClassicalProblemContextGenerator
import org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext.ProblemContextGenerator
import org.jetbrains.research.benchmark.assistant.tasks.builder.CodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.RepositoryBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.TaskBuilderFactory
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended
import org.jetbrains.research.benchmark.assistant.vcs.repository.metadata.findMatchingProjectMetadataProvider

internal interface TaskGenerator {
    suspend fun generateTaskFrom(pr: PullRequest): SWETaskBuilder
    suspend fun generateTaskFrom(prId: PRIdentifier): SWETaskBuilder
    suspend fun generateTaskFrom(commit: Commit): SWETaskBuilder
}

class TaskGeneratorImpl(
    private val taskBuilderFactory: TaskBuilderFactory,
    private val vcs: VersionControlServices,
    private val patchClassifier: PatchClassifier,
    private val fetchVersion: Boolean,
    private val problemContextGenerator: ProblemContextGenerator = ClassicalProblemContextGenerator()
): TaskGenerator {
    private val logger = LoggerFactory.create(TaskGenerator::class)

    override suspend fun generateTaskFrom(pr: PullRequest): SWETaskBuilder {
        val prId = PRIdentifier(repoOwner = pr.owner, repoName = pr.repo, pullNumber = pr.number)
        return generateTaskFrom(prId)
    }

    override suspend fun generateTaskFrom(prId: PRIdentifier): SWETaskBuilder {
        logger.info { "Generating task for PR#${prId.pullNumber} in ${prId.repoOwner}/${prId.repoName}" }
        val builder = taskBuilderFactory(prId)
        val prExtended = vcs.prService.getPRContext(prId)
        val prComments = vcs.prService.getPRComments(prId)
        val resolvedIssues = getResolvedIssues(prExtended)

        builder.repository.commit = prExtended.baseCommit
        builder.repository.setVersion(prId.getBaseCommitIdentifier(prExtended))
        builder.repository.setCloneUrls()

        builder.codeChange.resolvingIssueIds = resolvedIssues.map { it.id }
        builder.codeChange.createdAt = prExtended.createdAt
        builder.codeChange.setPatches(prId)
        builder.codeChange.isCommit = false

        builder.problemContext =
            problemContextGenerator
                .generateProblemContext(
                    prExtended = prExtended,
                    prComments = prComments,
                    resolvedIssues = resolvedIssues
                )

        return builder
    }

    override suspend fun generateTaskFrom(commit: Commit): SWETaskBuilder {
        logger.info { "Generating task for commit#${commit.sha} in ${commit.repoOwner}/${commit.repoName}" }
        val builder = taskBuilderFactory(commit)
        val resolvedIssues = getResolvedIssues(commit)

        builder.repository.commit = commit.parentHashes.first()
        builder.repository.setVersion(commit.identifier)
        builder.repository.setCloneUrls()

        builder.codeChange.setPatches(commit)
        builder.codeChange.createdAt = commit.committedDate
        builder.codeChange.resolvingIssueIds = resolvedIssues.map { it.id }
        builder.codeChange.isCommit = true


        builder.problemContext =
            problemContextGenerator
                .generateProblemContext(commit, resolvedIssues)

        return builder
    }

    private suspend fun getResolvedIssues(prExtended: PullRequestExtended): List<Issue> {
        val resolvedIssueIds = extractIssueReferences(prExtended)
        return fetchIssues(resolvedIssueIds, prExtended.owner, prExtended.repo)
    }

    private suspend fun getResolvedIssues(commit: Commit): List<Issue> {
        val resolvedIssueIds = extractIssueReferences(commit)
        return fetchIssues(resolvedIssueIds, commit.repoOwner, commit.repoName)
    }

    private suspend fun fetchIssues(issueIds: List<String>, owner: String, repo: String): List<Issue> =
        issueIds.mapNotNull { issueId ->
            try {
                vcs.issueService.getIssue(owner, repo, issueId)
            } catch (e: CredentialRejectedException) {
                throw e
            } catch (e: Exception) {
                logger.warning { "Failed to fetch issue #$issueId in $owner/$repo: ${e.message}" }
                null
            }
        }


    /**
     * Extracts the issue numbers referenced in a pull request's closing issues.
     *
     * @param prOverview An object representing the pull request, including its closing issues and other metadata.
     * @return A list of issue numbers as strings. If no issue numbers are found, an empty list is returned.
     */
    private suspend fun extractIssueReferences(
        prOverview: PullRequestExtended
    ): List<String> {
        val combinedText = listOf(prOverview.title, prOverview.body, prOverview.commits.map { it.message }).joinToString("\n")
        /* prOverview.closingIssues contains the issues that were auto-closed by github. However, sometimes issues are
        referenced and supposed to be closed, but were not actually closed for a variety of reasons. Because of this, we
        have to manually check for closing issues references as well*/
        val allIssueReferences =
            vcs.issueService.extractExistingResolvingIssueReferences(combinedText, prOverview.owner, prOverview.repo) +
                    prOverview.closingIssues.toSet()

        logger.info { "Resolved issue numbers: ${allIssueReferences.joinToString(separator = ", ")}" }

        return allIssueReferences.toList()
    }

    private suspend fun extractIssueReferences(commit: Commit): List<String> {
        val existingIssueReferences = vcs.issueService.extractExistingResolvingIssueReferences(
            commit.message,
            commit.repoOwner,
            commit.repoName
        )

        logger.info { "Resolved issue numbers: ${existingIssueReferences.joinToString(separator = ", ")}" }
        return existingIssueReferences.toList()
    }

    private suspend fun getProjectMetadata(commit: CommitIdentifier) =
        findMatchingProjectMetadataProvider(
            owner = commit.repoOwner,
            name = commit.repoName,
            commitSha = commit.sha,
            repoService = vcs.repoService
        ) ?: run {
            logger.warning { "No Build system found for ${commit.repoOwner}/${commit.repoName}" }
            logger.warning { "Version information will not be available for this project" }
            null
        }

    private suspend fun CodeChangeBuilder.setPatches(prId: PRIdentifier): ExtractedPatches {
        logger.debug { "Collecting patches for pr ${prId.pullNumber}" }
        val diffs = vcs.prService.getDiffs(prId)
        return setPatches(diffs)
    }

    private suspend fun CodeChangeBuilder.setPatches(commit: Commit): ExtractedPatches {
        logger.debug { "Collecting patches for commit ${commit.sha}" }
        val diffs = vcs.commitService.getDiffs(commit)
        return setPatches(diffs)
    }

    private suspend fun CodeChangeBuilder.setPatches(diffs: String): ExtractedPatches {
        val patches = patchClassifier.splitPatch(diffs)

        logger.debug { "Extracted Code Patch: ${patches.codePatch}" }
        logger.debug { "Extracted Test Patch: ${patches.testPatch}" }

        this.codePatch = patches.codePatch
        this.testPatch = patches.testPatch

        return patches
    }

    private fun RepositoryBuilder.setCloneUrls() {
        val urls = vcs.repoService.getURLs(owner, name)
        this.apply {
            httpUrl = urls.http
            sshUrl = urls.ssh
        }
    }

    private suspend fun RepositoryBuilder.setVersion(commit: CommitIdentifier) {
        if (fetchVersion) {
            val projectMetadata = getProjectMetadata(commit)
            projectMetadata?.let { this.version = it.getVersion() } ?: run {
                logger.warning { "No version information found for ${commit.repoOwner}/${commit.repoName}" }
            }
        }
    }

    private class CommitIdentifier(val repoOwner: String, val repoName: String, val sha: String)
    private val Commit.identifier: CommitIdentifier get() = CommitIdentifier(repoOwner, repoName, sha)
    private fun PRIdentifier.getBaseCommitIdentifier(prExtended: PullRequestExtended) = CommitIdentifier(repoOwner, repoName, prExtended.baseCommit)
}

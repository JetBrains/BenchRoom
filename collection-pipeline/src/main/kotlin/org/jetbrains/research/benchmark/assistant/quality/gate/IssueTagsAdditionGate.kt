package org.jetbrains.research.benchmark.assistant.quality.gate

import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import java.nio.file.Path

class IssueTagsAdditionGate(
    private val issueServices: List<IssueService>
) : QualityGate {

    override suspend fun checkAndReturnRepairedTask(
        task: SWETask,
        copyToDockerfileDir: Path?
    ): QualityGateResult {
        val resolvingIssueIds = task.codeChange.resolvingIssueIds

        if (resolvingIssueIds.isNullOrEmpty()) {
            logger.info { "No resolving issues for task ${task.instanceId}, skipping tag addition" }
            return QualityGateResult(true, task)
        }

        val tags = collectTagsFromIssues(task, resolvingIssueIds)
        val taskWithTags = createTaskWithTags(task, tags)

        logger.info { "Added ${tags?.size ?: 0} distinct tags to ${task.instanceId}" }
        return QualityGateResult(true, taskWithTags)
    }

    private suspend fun collectTagsFromIssues(task: SWETask, issueIds: List<String>): Set<String>? {
        val tags = mutableSetOf<String>()

        for (issueId in issueIds) {
            fetchIssueFromServices(task, issueId)?.let { issue ->
                tags.addAll(issue.tags)
            }
        }

        return tags.ifEmpty { task.problemContext.tags }
    }

    private suspend fun fetchIssueFromServices(task: SWETask, issueId: String): Issue? {
        for ((index, issueService) in issueServices.withIndex()) {
            try {
                val issue = issueService.getIssue(
                    owner = task.repository.owner,
                    name = task.repository.name,
                    issueId = issueId
                )
                logger.debug { "Fetched ${issue.tags.size} tags from issue $issueId using service ${index + 1} for task ${task.instanceId}" }
                return issue
            } catch (e: Exception) {
                logger.debug { "Service ${index + 1} failed to fetch issue $issueId for task ${task.instanceId}: ${e.message}" }
            }
        }

        logger.warning { "Failed to fetch issue $issueId from all ${issueServices.size} service(s) for task ${task.instanceId}" }
        return null
    }

    private fun createTaskWithTags(task: SWETask, tags: Set<String>?): SWETask {
        val problemContextWithTags = task.problemContext.copy(tags = tags)

        return SWETask(
            instanceId = task.instanceId,
            problemContext = problemContextWithTags,
            repository = task.repository,
            codeChange = task.codeChange,
            tests = task.tests,
            unknownEntries = task.unknownEntries
        )
    }
}
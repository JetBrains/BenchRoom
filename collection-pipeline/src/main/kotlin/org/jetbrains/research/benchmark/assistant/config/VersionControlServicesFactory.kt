package org.jetbrains.research.benchmark.assistant.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueSystemId
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MainConfig
import org.jetbrains.research.benchmark.assistant.util.getGitHubToken
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.issue.CachedIssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubIssueService
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.jira.JiraIssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.YouTrackIssueService

fun VersionControlServices.Companion.fromConfig(
    mainConfig: MainConfig,
): VersionControlServices {
    return forGitHub(token = getGitHubToken(), issueService = mainConfig.createIssueService())
}

fun MainConfig.createIssueService(): IssueService = CachedIssueService(
    when (issueSystem.provider) {
        IssueSystemId.GITHUB -> GitHubIssueService()
        IssueSystemId.YOUTRACK -> YouTrackIssueService(
            issueSystem.url?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("issue_system.url must be configured for YouTrack"),
        )
        IssueSystemId.JIRA -> JiraIssueService(issueSystem.jiraUrl)
    }
)

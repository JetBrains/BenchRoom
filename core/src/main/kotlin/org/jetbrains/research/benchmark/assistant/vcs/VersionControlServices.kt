package org.jetbrains.research.benchmark.assistant.vcs

import org.jetbrains.research.benchmark.assistant.vcs.commit.CachedCommitService
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubCommitService
import org.jetbrains.research.benchmark.assistant.vcs.issue.CachedIssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubIssueService
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.YouTrackIssueService
import org.jetbrains.research.benchmark.assistant.vcs.pr.CachedPRService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubPRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.repository.CachedRepoService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubRepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubSearchService
import org.jetbrains.research.benchmark.assistant.vcs.search.SearchService

class VersionControlServices(
    val searchService: SearchService,
    val repoService: RepoService,
    val prService: PRService,
    val commitService: CommitService,
    val issueService: IssueService
) {
    companion object {
        fun forGitHub(
            token: String,
            issueService: IssueService = CachedIssueService(GitHubIssueService()),
        ): VersionControlServices = VersionControlServices(
            issueService = issueService,
            searchService = GitHubSearchService(),
            repoService = CachedRepoService(GitHubRepoService(issueService)),
            prService = CachedPRService(GitHubPRService(token)),
            commitService = CachedCommitService(GitHubCommitService(token)),
        )

    }
}

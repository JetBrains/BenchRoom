package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubComment


internal fun isHumanComment(it: GitHubComment): Boolean =
    !it.user.type.lowercase().contains("bot") &&
            !it.user.login.lowercase().contains("bot") &&
            it.performedViaGitHubApp == null &&
            !knownBotLogins.contains(it.user.login.lowercase())


/**
 * A predefined set of GitHub user logins that are recognized as bots.
 *
 * This set is used to filter out comments made by specific bot accounts during
 * the processing of pull request comments. It helps ensure that only relevant comments
 * from non-bot users are considered in operations like analysis or data aggregation.
 */
private val knownBotLogins = setOf(
    "codecov-commenter",
    "prettier-ci",
    "netlify",
    "vercel",
    "dco-check",
    "backport",
    "github-actions"
)
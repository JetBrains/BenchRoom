package org.jetbrains.research.benchmark.assistant.tasks.builder

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/**
 * The id a task built from a code change gets. Search asks a dataset about a change before any task
 * exists for it, so it has to derive the very id the task would later be stored under.
 */
fun taskInstanceId(owner: String, repoName: String, changeId: String): String = "${owner}_$repoName-$changeId"

val PRIdentifier.changeId: String get() = pullNumber.toString()

val PullRequest.changeId: String get() = number.toString()

val Commit.changeId: String get() = sha.take(7)

val PullRequest.taskInstanceId: String get() = taskInstanceId(owner, repo, changeId)

val Commit.taskInstanceId: String get() = taskInstanceId(repoOwner, repoName, changeId)

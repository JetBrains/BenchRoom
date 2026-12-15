package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService

class TestNewAPIsCommitFilter(
    val patchValidator: AIJudge<String, Boolean>,
    val commitService: CommitService
) : CommitFilter() {

    override val isExpensive: Boolean
        get() = true

    override suspend fun validate(commit: Commit): Boolean =
        patchValidator.evaluate(commitService.getDiffs(commit)).also {
            if (!it) commit.logger.debug { "Commit ${commit.sha} has an invalid patch according to AI judge" }
        }
}

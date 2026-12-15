package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

class TestUpdatedAPIsFilter(val patchValidator: AIJudge<String, Boolean>, val prService: PRService) : PullRequestFilter() {

    override val isExpensive: Boolean
        get() = true

    override suspend fun validate(pr: PullRequest): Boolean =
        patchValidator.evaluate(prService.getDiffs(pr.identifier)).also {
            if (!it) pr.logger.debug { "PR ${pr.number} has an invalid patch" }
        }
}
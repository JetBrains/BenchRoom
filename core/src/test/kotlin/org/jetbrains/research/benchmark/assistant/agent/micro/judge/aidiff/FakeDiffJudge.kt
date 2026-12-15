package org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge

class FakeDiffJudge(
    private val verdict: DiffVerdict,
    private val failure: Exception? = null,
) : AIJudge<CodeChange, DiffVerdict> {
    override val id: String = "fake_diff_judge"
    var lastInput: CodeChange? = null
        private set

    override suspend fun evaluate(input: CodeChange): DiffVerdict {
        lastInput = input
        failure?.let { throw it }
        return verdict
    }
}

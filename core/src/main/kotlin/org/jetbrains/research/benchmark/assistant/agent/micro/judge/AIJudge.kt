package org.jetbrains.research.benchmark.assistant.agent.micro.judge

import ai.koog.prompt.llm.LLModel

interface AIJudge<Input, Output> {
    val id: String
    suspend fun evaluate(input: Input): Output
}

data class JudgeResult<R : Any>(
    val judgeId: String,
    val result: R
)

data class JudgeModel(
    val model : LLModel,
    val temperature: Double = 0.0
)
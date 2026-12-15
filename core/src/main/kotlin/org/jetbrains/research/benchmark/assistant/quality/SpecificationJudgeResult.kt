package org.jetbrains.research.benchmark.assistant.quality

import kotlinx.serialization.Serializable

@Serializable
data class SpecificationJudgeResult(
    val underspecification: TaskProblemSeverity,
    val testOverspecification: TaskProblemSeverity
)

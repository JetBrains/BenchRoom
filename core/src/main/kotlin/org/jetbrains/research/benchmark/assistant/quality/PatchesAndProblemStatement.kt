package org.jetbrains.research.benchmark.assistant.quality

import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

data class PatchesAndProblemStatement(
    val codePatch: String,
    val testPatch: String,
    val problemStatement: String
)

internal val SWETaskBuilder.patchesAndProblemStatement get() = PatchesAndProblemStatement(
    codePatch = checkNotNull(this.codeChange.codePatch) { "Cannot validate task without code patch." },
    testPatch = requireNotNull(this.codeChange.testPatch) { "Cannot validate task without test patch." },
    problemStatement = requireNotNull(this.problemContext?.problemStatement) { "Cannot validate task without problem statement." }
)

internal val SWETask.patchesAndProblemStatement get() = PatchesAndProblemStatement(
    this.codeChange.codePatch,
    this.codeChange.testPatch,
    this.problemContext.problemStatement
)
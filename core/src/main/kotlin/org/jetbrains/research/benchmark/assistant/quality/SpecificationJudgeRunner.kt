package org.jetbrains.research.benchmark.assistant.quality

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import java.util.concurrent.atomic.AtomicInteger

internal enum class JudgeSelection {
    BOTH,
    UNDERSPECIFICATION,
    OVERSPECIFICATION
}

fun combineSpecificationResults(
    underspecification: Map<String, TaskProblemSeverity>,
    testOverspecification: Map<String, TaskProblemSeverity>
): Map<String, SpecificationJudgeResult> {
    val onlyInUnderspecification = underspecification.keys - testOverspecification.keys
    val onlyInOverspecification = testOverspecification.keys - underspecification.keys
    (onlyInUnderspecification + onlyInOverspecification).sorted().forEach { id ->
        println("WARNING: $id is missing from ${if (id in onlyInUnderspecification) "test overspecification" else "underspecification"} results and will be dropped")
    }
    return underspecification.keys.intersect(testOverspecification.keys)
        .associateWith { id ->
            SpecificationJudgeResult(
                underspecification = underspecification.getValue(id),
                testOverspecification = testOverspecification.getValue(id)
            )
        }
}

suspend fun <I, O> runWithRetry(
    judge: AIJudge<I, O>,
    input: I,
    maxRetries: Int = 3
): O? {
    repeat(maxRetries) {
        val result = runCatching { judge.evaluate(input) }
        if (result.isSuccess) return result.getOrThrow()
    }
    return null
}

suspend fun <O> runBatch(
    judge: AIJudge<PatchesAndProblemStatement, O>,
    tasks: List<SWETask>,
    maxConcurrency: Int = 20,
    maxRetries: Int = 3
): Map<String, O> = coroutineScope {
    val semaphore = Semaphore(maxConcurrency)
    val tasksCompleted = AtomicInteger(0)

    val deferred = tasks.associateWith {
        async {
            semaphore.withPermit {
                val result = runWithRetry(judge, it.patchesAndProblemStatement, maxRetries)
                print("\rEvaluation progress: ${tasksCompleted.incrementAndGet()}/${tasks.size} tasks completed")
                result
            }
        }
    }

    deferred
        .mapValues { it.value.await() }
        .filterValues { it != null }
        .mapValues { it.value!! }
        .mapKeys { it.key.instanceId }
        .also { println() }
}

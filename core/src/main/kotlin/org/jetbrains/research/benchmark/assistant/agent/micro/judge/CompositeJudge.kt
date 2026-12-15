package org.jetbrains.research.benchmark.assistant.agent.micro.judge

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.collections.map

/**
 * Represents an abstract composite-based AI judge that delegates the evaluation process
 * to multiple individual judges and aggregates their results to produce a final decision.
 *
 * @param delegates A list of AI judges responsible for independently evaluating and producing results.
 */
abstract class CompositeJudge<Input, Output : Any>(
    private val delegates: List<AIJudge<Input, Output>>
) : AIJudge<Input, Output> {

    /**
     * Evaluates the given input using multiple delegates and aggregates their results to produce a final result.
     *
     * @param input The input string to be evaluated by the delegates.
     * @return The aggregated result of the evaluation performed by the delegates.
     */
    override suspend fun evaluate(input: Input): Output = coroutineScope {
        if (delegates.isEmpty()) {
            error("No delegates provided")
        }
        
        val results = delegates.map { delegate ->
            async {
                JudgeResult(
                    judgeId = delegate.id,
                    result = delegate.evaluate(input)
                )
            }
        }.awaitAll()

        aggregate(input, results)
    }

    /**
     * Combines the results of multiple judges for the given input and produces a single aggregated result.
     *
     * @param input The evaluation input, including instructions, a list of items, and additional context.
     * @param results A list of results from the individual judges, containing the judge ID and the respective result.
     * @return The final aggregated result after processing the input and results from all judges.
     */
    protected abstract suspend fun aggregate(
        input: Input,
        results: List<JudgeResult<Output>>
    ): Output
}


/**
 * A specialized composite judge implementation that aggregates binary (Boolean) evaluation results
 * from a list of AI judges. The aggregation is performed by determining the majority of `true` or `false`
 * results among the evaluations returned by the delegated judges. If there is a tie, this implementation
 * defaults to returning `true`.
 *
 * @constructor Initializes the `BinaryCompositeJudge` with a list of individual AI judges.
 * @param judges A list of `AIJudge<Boolean>` instances whose evaluation results will be aggregated.
 *
 * @property id Unique identifier for this type of composite judge, which is `"binary_composite_judge"`.
 */
class BinaryCompositeJudge<Input>(
    judges: List<AIJudge<Input, Boolean>>
) : CompositeJudge<Input, Boolean>(judges) {

    override val id: String = "binary_composite_judge"

    override suspend fun aggregate(
        input: Input,
        results: List<JudgeResult<Boolean>>
    ): Boolean {
        // Count the number of true and false results
        val trueCount = results.count { it.result }
        val falseCount = results.count { !it.result }

        // Return the majority result
        return trueCount >= falseCount
    }
}

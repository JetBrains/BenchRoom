package org.jetbrains.research.benchmark.assistant.agent.micro.judge

/**
 * A fake implementation of the `AIJudge` interface for testing purposes.
 *
 * @constructor Creates a `FakeJudge` instance with a specified ID and predefined evaluation result.
 * @param id The unique identifier for the judge.
 * @param result The result that the judge will always return during evaluation.
 *
 * This class is primarily used in tests to simulate a judge with deterministic behavior.
 * It allows for controlled and repeatable test scenarios without requiring complex logic
 * in the evaluation process.
 */
class FakeJudge(
    override val id: String,
    private val result: Boolean
) : AIJudge<String, Boolean> {
    
    override suspend fun evaluate(input: String): Boolean = result
}
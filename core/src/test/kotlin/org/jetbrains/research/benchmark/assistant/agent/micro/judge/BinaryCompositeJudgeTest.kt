package org.jetbrains.research.benchmark.assistant.agent.micro.judge

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith

class BinaryCompositeJudgeTest {

    @Test
    fun `test majority true votes returns true`() = runTest {
        // Create fake judges
        val trueJudge1 = FakeJudge("true_judge_1", true)
        val trueJudge2 = FakeJudge("true_judge_2", true)
        val falseJudge = FakeJudge("false_judge", false)

        // Create the composite judge with majority true votes
        val binaryCompositeJudge = BinaryCompositeJudge(listOf(trueJudge1, trueJudge2, falseJudge))

        // Test the evaluation
        val result = binaryCompositeJudge.evaluate("test input")

        // Verify the result is true (majority)
        assertTrue(result, "Result should be true when majority of judges return true")
    }

    @Test
    fun `test majority false votes returns false`() = runTest {
        // Create fake judges
        val trueJudge = FakeJudge("true_judge", true)
        val falseJudge1 = FakeJudge("false_judge_1", false)
        val falseJudge2 = FakeJudge("false_judge_2", false)

        // Create the composite judge with majority false votes
        val binaryCompositeJudge = BinaryCompositeJudge(listOf(trueJudge, falseJudge1, falseJudge2))

        // Test the evaluation
        val result = binaryCompositeJudge.evaluate("test input")

        // Verify the result is false (majority)
        assertFalse(result, "Result should be false when majority of judges return false")
    }

    @Test
    fun `test tie votes returns true`() = runTest {
        // Create fake judges
        val trueJudge = FakeJudge("true_judge", true)
        val falseJudge = FakeJudge("false_judge", false)

        // Create the composite judge with equal true and false votes
        val binaryCompositeJudge = BinaryCompositeJudge(listOf(trueJudge, falseJudge))

        // Test the evaluation
        val result = binaryCompositeJudge.evaluate("test input")

        // Verify the result is true in case of a tie (trueCount == falseCount)
        // This is because the BinaryCompositeJudge returns true when trueCount >= falseCount
        assertTrue(result, "Result should be true when there is a tie in votes")
    }

    @Test
    fun `test empty judges list throws exception`() = runTest {
        // Create the composite judge with no judges
        val binaryCompositeJudge = BinaryCompositeJudge<String>(emptyList())

        // Test the evaluation - should throw an IllegalStateException
        val exception = assertFailsWith<IllegalStateException>(
            message = "Empty judges list should throw an IllegalStateException",
            block = { binaryCompositeJudge.evaluate("test input") }
        )

        // Verify the exception message
        assertEquals("No delegates provided", exception.message, "Exception message should be 'No delegates provided'")
    }

    @Test
    fun `test judge id is correct`() {
        val binaryCompositeJudge = BinaryCompositeJudge<String>(emptyList())
        assertEquals("binary_composite_judge", binaryCompositeJudge.id, "Judge ID should be 'binary_composite_judge'")
    }
}

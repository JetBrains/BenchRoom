package org.jetbrains.research.benchmark.assistant.quality.gate

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.testutils.CALCULATOR_INITIAL_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.testutils.calculatorPullRequest
import org.jetbrains.research.benchmark.assistant.testutils.calculatorRepository
import org.jetbrains.research.benchmark.assistant.testutils.calculatorSWETask
import org.jetbrains.research.benchmark.assistant.testutils.calculatorZipPath
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Tag("docker")
@Execution(ExecutionMode.CONCURRENT)
class TestCommandExecutionGateTest {

    val gate = TestCommandExecutionGate(
        DockerContainerService(),
        HeuristicTestOutputClassifier()
    )

    @Test
    fun `rejects unbuildable dockerfile`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val task = calculatorSWETask(
            instanceId = "invalid_dockerfile",
            repository = calculatorRepository(dockerFileContent = "invalid dockerfile")
        )
        val result = gate.checkAndReturnRepairedTask(task)

        assertFalse(result.isSatisfied, "Should reject unbuildable dockerfile")
    }

    @Test
    fun `rejects fail-to-pass test not failing before test patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val task = calculatorSWETask(
            instanceId = "F2P-problem-1",
            failToPass = listOf("SumTest")
        )
        val result = gate.checkAndReturnRepairedTask(
            task,
            copyToDockerfileDir = calculatorZipPath
        )

        assertFalse(
            result.isSatisfied,
            "Should reject task with passing fail-to-pass test before test patch"
        )
    }

    @Test
    fun `rejects fail-to-pass test not failing if there are multiple tests`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val task = calculatorSWETask(
            instanceId = "F2P-problem-2",
            failToPass = listOf("ProductTest", "SumTest")
        )
        val result = gate.checkAndReturnRepairedTask(
            task,
            copyToDockerfileDir = calculatorZipPath
        )

        assertFalse(
            result.isSatisfied,
            "Should reject task with passing fail-to-pass test before test patch if there are multiple"
        )
    }

    @Test
    fun `rejects pass-to-pass test not passing before test patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val task = calculatorSWETask(
            instanceId = "P2P-problem",
            failToPass = listOf("ProductTest"),
            passToPass = listOf("ProductTest")
        )
        val result = gate.checkAndReturnRepairedTask(
            task,
            copyToDockerfileDir = calculatorZipPath
        )

        assertFalse(
            result.isSatisfied,
            "Should reject task with failing pass-to-pass test before test patch"
        )
    }

    @Test
    fun `rejects fail-to-pass test not passing after code patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val task = calculatorSWETask(
            instanceId = "F2P-problem-3",
            repository = calculatorRepository(
                commit = CALCULATOR_INITIAL_COMMIT,
            ),
            codeChange = calculatorPullRequest(
                codePatch = """
                diff --git a/src/main/kotlin/Main.kt b/src/main/kotlin/Main.kt
                index c976a3a..2978653 100644
                --- a/src/main/kotlin/Main.kt
                +++ b/src/main/kotlin/Main.kt
                @@ -7,4 +7,13 @@ fun sum(values: Array<Int>?): Int {
                         result += value
                     }
                     return result
                +}
                +
                +fun product(values: Array<Int>?): Int {
                +    var result = 1
                +    if (values == null) return 0
                +    for (value in values) {
                +        result *= value
                +    }
                +    return result
                 }
                \ No newline at end of file
            """.trimIndent(),
                testPatch = """
                diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt
                index 702613b..a404c10 100644
                --- a/src/test/kotlin/SumTest.kt
                +++ b/src/test/kotlin/SumTest.kt
                @@ -7,4 +7,9 @@ class SumTest {
                     fun testSum() {
                         assertEquals(10, sum(arrayOf(4, 6)))
                     }
                +
                +    @Test
                +    fun testNull() {
                +        assertEquals(0, sum(null))
                +    }
                 }
                \ No newline at end of file
                 """.trimIndent(),
            ),
            failToPass = listOf("SumTest")
        )

        val result = gate.checkAndReturnRepairedTask(
            task,
            copyToDockerfileDir = calculatorZipPath
        )

        assertFalse(
            result.isSatisfied,
            "Should reject task with failing test after test patch"
        )
    }

    @Test
    fun `accepts working task`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val task = calculatorSWETask(
            instanceId = "working-task",
            failToPass = listOf("ProductTest"),
            passToPass = listOf("SumTest")
        )
        val result = gate.checkAndReturnRepairedTask(
            task,
            copyToDockerfileDir = calculatorZipPath
        )

        assertTrue(result.isSatisfied, "Should accept working task")
    }

}
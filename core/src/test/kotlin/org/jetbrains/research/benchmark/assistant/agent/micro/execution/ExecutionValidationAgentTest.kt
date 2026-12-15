package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.Message.Tool
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.agent.anyMessageMatches
import org.jetbrains.research.benchmark.assistant.agent.micro.HeuristicTestSuitePathExtractor
import org.jetbrains.research.benchmark.assistant.agent.micro.TestSuitePathExtractor
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.tasks.builder.CodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.RepositoryBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tools.DockerCommandExecutor
import org.jetbrains.research.benchmark.assistant.tools.subgraph.CleanBuildFinishTool
import org.jetbrains.research.benchmark.assistant.tools.subgraph.CompileTestFinishTool
import org.jetbrains.research.benchmark.assistant.tools.subgraph.EnvironmentSetupFinishTool
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.BASE_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.COMMIT_WITHOUT_PRODUCT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.INITIAL_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.SUM_NULL_SAFE_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.codePatchNecessaryForTestPatchCompilation
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.codePatchThatBreaksBuild
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.failToPassAndAlwaysFailingTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.failToPassAndPassToPassTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.failingTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.nonTestedCodePatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.onlyPassingTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.passToPassTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.testedCodePatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.unapplicableCodePatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.unapplicableTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.uncompilableTestPatch
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import ai.koog.agents.core.tools.Tool as CoreTool

@Tag("docker")
@Execution(ExecutionMode.CONCURRENT)
class ExecutionValidationAgentTest {
    private val containerService = DockerContainerService()
    private val calculatorConfig = DockerRuntimeConfigs.calculatorConfig
    private val fakeExecutor = ExecutionValidationLLMFakePromptExecutor(calculatorConfig.image)

    @Test
    fun `rejects project that cannot be set up`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            repository = impossibleToSetUp,
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(RejectionReason.ProjectSetupFailed(""))

        assertEquals(expectedResult, result)
    }

    @Test
    fun `rejects task with no failing test after test patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            codePatch = nonTestedCodePatch,
            testPatch = onlyPassingTestPatch,
            baseCommit = SUM_NULL_SAFE_COMMIT
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(RejectionReason.AllTestsPassingWithoutCodePatch, mapOf("" to listOf("mvn compile")))

        assertEquals(expectedResult, result)
    }

    @Test
    fun `rejects task with uncompilable test patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatchNecessaryForTestPatchCompilation,
            testPatch = uncompilableTestPatch,
            baseCommit = COMMIT_WITHOUT_PRODUCT
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, mapOf("" to listOf("mvn compile")))

        assertEquals(expectedResult, result)
    }

    /**
     * The other uncompilable-patch tests use the Maven heuristic, which always classifies the compilation error as
     * ERROR, so they pass even without the compilation step. Here the classifier reads it as a test failure, as the
     * AI classifier can, and only the compilation command's exit code rejects the task.
     */
    @Test
    fun `rejects uncompilable test patch even when the classifier reads the compilation error as a test failure`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent(testOutputClassifier = CompilationErrorAsFailureClassifier())

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatchNecessaryForTestPatchCompilation,
            testPatch = uncompilableTestPatch,
            baseCommit = COMMIT_WITHOUT_PRODUCT
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, mapOf("" to listOf("mvn compile"))), result)
    }

    /**
     * The replayed `mvn clean compile` deletes the test classes, and `mvn surefire:test` does not build them, so
     * after the revert only the compilation command creates them. If it ran between the rerun and the remeasure,
     * the rerun would find no tests, which this classifier reads as a failure, and the remeasure would pass. A code
     * patch that changes nothing tested would then be accepted.
     */
    @Test
    fun `compilation command does not turn a test command that does not build its tests into fail-to-pass`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val executor = ExecutionValidationLLMFakePromptExecutor(
            calculatorConfig.image,
            setupCommand = "mvn clean compile",
            testCommand = { "mvn surefire:test -Dtest=$it" },
            unreportedPreparation = "mvn test-compile",
        )
        val agent = createExecutionValidationAgent(executor = executor, testOutputClassifier = CompilationErrorAsFailureClassifier())

        val result = agent.executeCalculatorDefaults(
            codePatch = nonTestedCodePatch,
            testPatch = onlyPassingTestPatch,
            baseCommit = SUM_NULL_SAFE_COMMIT
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.AllTestsPassingWithoutCodePatch, mapOf("" to listOf("mvn clean compile"))), result)
    }

    /**
     * The test patch compiles, and the classifier reads every SumTest run as ERROR. With a compilation command whose
     * exit code shows the tests compile, SumTest is only dropped from the candidates and ProductTest is still
     * fail-to-pass.
     */
    @Test
    fun `classifier error does not reject a task whose compilation command succeeds`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent(testOutputClassifier = SuiteAsErrorClassifier("SumTest"))

        val result = agent.executeCalculatorDefaults(
            codePatch = testedCodePatch,
            testPatch = failToPassAndPassToPassTestPatch,
            baseCommit = BASE_COMMIT,
        )

        assertTrue(result is ExecutionValidationAgentResult.Accepted, "Result should be accepted, but was rejected: $result")
        assertEquals(listOf(TestSuite("ProductTest", "mvn test -Dtest=ProductTest", "mvn test-compile")), result.failToPass)
        assertEquals(emptyList(), result.passToPass)
    }

    /**
     * Same task as above, but the agent finds a compilation command for ProductTest only. For SumTest the classifier's
     * ERROR is then the only compilation signal, so the task is rejected although ProductTest has a command.
     */
    @Test
    fun `classifier error rejects a task when that suite has no compilation command`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val executor = ExecutionValidationLLMFakePromptExecutor(calculatorConfig.image, suitesWithoutCompilationCommand = setOf("SumTest"))
        val agent = createExecutionValidationAgent(executor = executor, testOutputClassifier = SuiteAsErrorClassifier("SumTest"))

        val result = agent.executeCalculatorDefaults(
            codePatch = testedCodePatch,
            testPatch = failToPassAndPassToPassTestPatch,
            baseCommit = BASE_COMMIT,
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, mapOf("" to listOf("mvn compile"))), result)
    }

    private class SuiteAsErrorClassifier(private val suite: String) : TestOutputClassifier {
        private val heuristic = HeuristicTestOutputClassifier()
        override fun canClassify(testOutput: String) = true
        override suspend fun classify(testOutput: String) =
            if (suite in testOutput) TestOutput.ERROR else heuristic.classify(testOutput)
    }

    private class CompilationErrorAsFailureClassifier : TestOutputClassifier {
        private val heuristic = HeuristicTestOutputClassifier()
        override fun canClassify(testOutput: String) = true
        override suspend fun classify(testOutput: String) =
            heuristic.classify(testOutput).let { if (it == TestOutput.ERROR) TestOutput.FAILING else it }
    }

    @Test
    fun `tests are not run for the second time if they do not compile`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()
        val taskInstanceId = "test_uncompilable"
        val codePatch = codePatchNecessaryForTestPatchCompilation
        val testPatch = uncompilableTestPatch
        val baseCommit = COMMIT_WITHOUT_PRODUCT

        val container = containerService.startContainerWithNewProject(
            dockerConfig = calculatorConfig,
            repositoryUrl = "/root/calculator",
            commitHash = baseCommit,
        )

        val result = agent.executeCalculatorDefaults(
            taskInstanceID = taskInstanceId,
            codePatch = codePatch,
            testPatch = testPatch,
            container = container,
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, mapOf("" to listOf("mvn compile"))), result)

        val commands = container.actions.shellCommands()
        val mvnTestCommands = commands.filter { it.contains("mvn test") }
        assertTrue(mvnTestCommands.isNotEmpty(), "Should have run mvn test at least once during setup.")

        val revertIndex = commands.indexOfLast { it.startsWith("git restore") }
        assertTrue(revertIndex >= 0, "Expected the patch revert to be recorded")
        val commandsAfterRevert = commands.subList(revertIndex + 1, commands.size)
        assertTrue(commandsAfterRevert.any { it.contains("mvn test-compile") }, "Expected the compilation command after the revert. Found: $commandsAfterRevert")
        assertTrue(commandsAfterRevert.none { it.contains("mvn test -Dtest=") }, "mvn test should not run after the compilation failed. Found: $commandsAfterRevert")
    }

    /**
     * After the code patch is reverted, the agent's setup commands (here `mvn compile`) run again before the tests do,
     * so the tests cannot pick up classes compiled from the patched code. That second run is not recorded in the
     * container's history, so the test cannot see it there: a wrapper around `mvn` logs each Maven goal and whether
     * the code patch was applied at that moment, for example `compile with-code-patch`.
     */
    @Test
    fun `setup commands run again on the reverted code before the tests do, and are recorded once`() =
        runTest(timeout = DOCKER_TEST_TIMEOUT) {
            val container = containerService.startContainerWithNewProject(
                dockerConfig = calculatorConfig,
                repositoryUrl = "/root/calculator",
                commitHash = BASE_COMMIT,
            )
            container.logEveryMavenGoal()

            createExecutionValidationAgent().executeCalculatorDefaults(
                codePatch = testedCodePatch,
                testPatch = failToPassAndPassToPassTestPatch,
                taskInstanceID = "calculator_setup_replay",
                container = container,
            )

            val mavenGoals = container.loggedMavenGoals()
            val setupOnRevertedCode = mavenGoals.indexOf("compile without-code-patch")
            val firstTestRunOnRevertedCode = mavenGoals.indexOf("test without-code-patch")
            assertTrue(setupOnRevertedCode >= 0, "mvn compile did not run after the code patch was reverted. Maven goals: $mavenGoals")
            assertTrue(
                setupOnRevertedCode < firstTestRunOnRevertedCode,
                "mvn compile must run before the tests on the reverted code. Maven goals: $mavenGoals",
            )
            assertEquals(
                1,
                container.actions.shellCommands().count { it == "mvn compile" },
                "Running the setup again must not add it to the history a second time",
            )
        }

    private suspend fun DockerContainer.logEveryMavenGoal() {
        runWithoutRecord(
            """
            cat > /usr/local/bin/mvn <<'SH'
            #!/bin/sh
            if git diff --quiet -- src/main; then patch=without-code-patch; else patch=with-code-patch; fi
            echo "$1 ${'$'}patch" >> $MAVEN_GOALS_LOG
            exec /usr/bin/mvn "$@"
            SH
            chmod +x /usr/local/bin/mvn
            """.trimIndent(),
            silent = true,
        )
    }

    private suspend fun DockerContainer.loggedMavenGoals(): List<String> =
        runWithoutRecord("cat $MAVEN_GOALS_LOG", silent = true).output.lines()

    @Test
    fun `the both-patches measurement is retaken after the revert instead of reused`() =
        runTest(timeout = DOCKER_TEST_TIMEOUT) {
            val container = containerService.startContainerWithNewProject(
                dockerConfig = calculatorConfig,
                repositoryUrl = "/root/calculator",
                commitHash = BASE_COMMIT,
            )

            val result = createExecutionValidationAgent().executeCalculatorDefaults(
                codePatch = testedCodePatch,
                testPatch = failToPassAndPassToPassTestPatch,
                taskInstanceID = "calculator_remeasure",
                container = container,
            )

            assertTrue(result is ExecutionValidationAgentResult.Accepted, "Result should be accepted, but was: $result")

            val commands = container.actions.shellCommands()
            val revertIndex = commands.indexOfLast { it.startsWith("git restore") }
            val afterRevert = commands.subList(revertIndex + 1, commands.size)

            val reapplyIndex = afterRevert.indexOfLast { it.startsWith("git apply") }
            assertTrue(reapplyIndex >= 0, "Code patch should be reapplied after the revert. Got: $afterRevert")
            assertTrue(
                afterRevert.drop(reapplyIndex).any { it.contains("-Dtest=") },
                "Tests should be rerun after the code patch is reapplied. Got: $afterRevert",
            )
        }

    @Test
    fun `python test patch results in no tests found when agent cannot handle python test paths`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()
        val container = containerService.startContainerWithNewProject(
            dockerConfig = calculatorConfig,
            repositoryUrl = "/root/calculator",
            commitHash = INITIAL_COMMIT,
        )

        val result = agent.executeCalculatorDefaults(
            taskInstanceID = "python_project",
            codePatch = pythonCodePatch,
            testPatch = pythonTestPatch,
            container = container,
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.NoTestsFound), result)
    }

    @Test
    fun `rejects when project setup reports no executable tests`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val executorThatReportsNoTests = ExecutionValidationLLMFakePromptExecutor(
            calculatorConfig.image,
            reportNoTests = true,
        )
        val agent = createExecutionValidationAgent(executor = executorThatReportsNoTests)

        val result = agent.executeCalculatorDefaults(
            codePatch = nonTestedCodePatch,
            testPatch = passToPassTestPatch,
            baseCommit = INITIAL_COMMIT,
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.NoTestsFound), result)
    }

    @Test
    fun `accepts task when at least one test passes after both patches`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            codePatch = testedCodePatch,
            testPatch = failToPassAndAlwaysFailingTestPatch,
            taskInstanceID = "calculator_mixed_test_results",
            baseCommit = BASE_COMMIT,
        )

        assertTrue(result is ExecutionValidationAgentResult.Accepted, "Result should be accepted, but was rejected: $result")
        assertEquals(
            listOf(TestSuite("ProductTest", "mvn test -Dtest=ProductTest", "mvn test-compile")),
            result.failToPass,
        )
        assertEquals(emptyList(), result.passToPass)
        assertEquals(mapOf("" to listOf("mvn compile")), result.setupCommands)
    }

    @Test
    fun `compilation step is not executed when project language is not compilable`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val fakeExecutorWithPythonSupport = ExecutionValidationLLMFakePromptExecutor(
            calculatorConfig.image,
            pythonTestMappings = mapOf("test_main.py" to "SumTest"),
        )
        val agent = createExecutionValidationAgent(executor = fakeExecutorWithPythonSupport)
        val container = containerService.startContainerWithNewProject(
            dockerConfig = calculatorConfig,
            repositoryUrl = "/root/calculator",
            commitHash = INITIAL_COMMIT,
        )

        agent.executeCalculatorDefaults(
            taskInstanceID = "python_project",
            codePatch = pythonCodePatch,
            testPatch = pythonTestPatch,
            container = container,
        )

        assertFalse(
            fakeExecutorWithPythonSupport.seenPrompts.any { it.anyMessageMatches("Compile the following test files") },
            "Compilation prompt should not have been shown for Python project",
        )
        val mvnTestCompileCommands = container.actions.filterIsInstance<ContainerAction.Run>()
            .filter { it.command.contains("mvn test-compile") }
        assertTrue(mvnTestCompileCommands.isEmpty(), "Should NOT have run mvn test-compile for non-compilable language (python)")
    }

    @Test
    fun `rejects task with fail_to_fail test`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            codePatch = nonTestedCodePatch,
            testPatch = failingTestPatch,
            baseCommit = INITIAL_COMMIT,
        )

        assertTrue(result is ExecutionValidationAgentResult.Rejected)
        assertTrue(result.reason.comments.contains(testsFailingAfterCodePatchComment),
            "expected comments to contain \"${testsFailingAfterCodePatchComment}\", but was \"$result\"")
        assertTrue(result.reason.comments.contains("mvn test"),
            "expected comments to contain \"mvn test\", but was \"$result\"")
    }

    @Test
    fun `accepts correct task - happy path`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val taskInstanceId = "calculator_1"
        val codePatch = testedCodePatch
        val testPatch = failToPassAndPassToPassTestPatch

        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatch,
            testPatch = testPatch,
            taskInstanceID = taskInstanceId,
            baseCommit = BASE_COMMIT,
        )

        // ContainerValidator runs the compilation command after applying the test patch to the generated image.
        // Without it, fail-to-pass tests run against the base commit's bytecode and pass.
        val expectedResult = ExecutionValidationAgentResult.Accepted(
            failToPass = listOf(TestSuite("ProductTest", "mvn test -Dtest=ProductTest", "mvn test-compile")),
            passToPass = listOf(TestSuite("SumTest", "mvn test -Dtest=SumTest", "mvn test-compile")),
            setupCommands = mapOf("" to listOf("mvn compile"))
        )

        assertTrue(result is ExecutionValidationAgentResult.Accepted, "Result should be accepted, but was rejected: $result")
        assertEquals(expectedResult.failToPass, result.failToPass)
        assertEquals(expectedResult.passToPass, result.passToPass)
        assertEquals(expectedResult.setupCommands, result.setupCommands)
    }

    @Test
    fun `rejects task with test patch that has no files`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            testPatch = "",
        )

        assertEquals(ExecutionValidationAgentResult.Rejected(RejectionReason.TestPatchHasNoTests), result)
    }

    @Test
    fun `rejects task when test patch fails to apply`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            testPatch = unapplicableTestPatch,
        )

        val rejected = result as ExecutionValidationAgentResult.Rejected
        assertNull(rejected.setupCommands)
        assertTrue(rejected.reason.comments.startsWith(testPatchApplicationFailedComment))
    }

    @Test
    fun `rejects task when code patch fails to apply`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent()

        val result = agent.executeCalculatorDefaults(
            testPatch = passToPassTestPatch,
            codePatch = unapplicableCodePatch,
            baseCommit = INITIAL_COMMIT,
        )

        val rejected = result as ExecutionValidationAgentResult.Rejected
        assertNull(rejected.setupCommands)
        assertTrue(rejected.reason.comments.startsWith(codePatchApplicationFailedComment))
    }

    @Test
    fun `rejects uncompilable task when agent runs test with shell prefix but reports clean command`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val executorWithPrefix = ExecutionValidationLLMFakePromptExecutor(
            calculatorConfig.image,
            testCommandPrefix = "echo running &&",
        )
        val agent = createExecutionValidationAgent(executor = executorWithPrefix)

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatchNecessaryForTestPatchCompilation,
            testPatch = uncompilableTestPatch,
            baseCommit = COMMIT_WITHOUT_PRODUCT,
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, mapOf("" to listOf("mvn compile")))
        assertEquals(expectedResult, result)
    }

    @Test
    fun `shows provided setup commands to agent`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val spyExecutor = ExecutionValidationLLMFakePromptExecutor(calculatorConfig.image)
        val agent = createExecutionValidationAgent(executor = spyExecutor)
        val setupCommands = mapOf("" to listOf("mvn clean install"))

        agent.executeCalculatorDefaults(
            repository = repositoryThatShouldNotBeSetUp,
            setupCommands = setupCommands,
        )

        spyExecutor.assertShown(rootLevelSetupCommandsHeader)
        spyExecutor.assertShown("mvn clean install")
    }

    @Test
    fun `shows module-specific setup commands to agent`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val spyExecutor = ExecutionValidationLLMFakePromptExecutor(calculatorConfig.image)
        val agent = createExecutionValidationAgent(executor = spyExecutor)
        val setupCommands = mapOf("core" to listOf("./gradlew :core:test"))

        agent.executeCalculatorDefaults(
            repository = repositoryThatShouldNotBeSetUp,
            setupCommands = setupCommands,
        )

        spyExecutor.assertShown(moduleSetupCommandsHeader("core"))
        spyExecutor.assertShown("./gradlew :core:test")
    }

    @Test
    fun `shows docker image explanation to agent`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val spyExecutor = ExecutionValidationLLMFakePromptExecutor(calculatorConfig.image)
        val agent = createExecutionValidationAgent(
            executor = spyExecutor,
        )

        agent.executeCalculatorDefaults(
            repository = repositoryThatShouldNotBeSetUp,
        )

        spyExecutor.assertShown(calculatorConfig.image.agentExplanation!!)
    }


    @Test
    fun `buildable check - rejects when patches are empty`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent(
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            codePatch = "",
            testPatch = "",
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(RejectionReason.PatchIsEmpty)

        assertEquals(expectedResult, result)
    }

    @Test
    fun `buildable check - rejects task when test patch fails to apply`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent(
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            testPatch = unapplicableTestPatch,
        )

        val rejected = result as ExecutionValidationAgentResult.Rejected
        assertTrue(rejected.reason.comments.startsWith(testPatchApplicationFailedComment))
        assertNull(rejected.setupCommands)
    }

    @Test
    fun `buildable check - rejects task when code patch fails to apply`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val agent = createExecutionValidationAgent(
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            testPatch = passToPassTestPatch,
            codePatch = unapplicableCodePatch,
            baseCommit = INITIAL_COMMIT,
        )

        val rejected = result as ExecutionValidationAgentResult.Rejected
        assertTrue(rejected.reason.comments.startsWith(codePatchApplicationFailedComment))
        assertNull(rejected.setupCommands)
    }

    @Test
    fun `buildable check - rejects project that fails to build after patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val executorThatFailsBuildAfterPatch = ExecutionValidationLLMFakePromptExecutor(
            calculatorConfig.image,
            buildFailsAfterPatch = true // We are testing the behaviour of rejection on failed build/setup; not how good it judges if the setup was bad
        )
        val agent = createExecutionValidationAgent(
            executor = executorThatFailsBuildAfterPatch,
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatchThatBreaksBuild,
            testPatch = "",
            baseCommit = BASE_COMMIT,
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(RejectionReason.BuildFailedAfterPatch(""))

        assertEquals(expectedResult, result)
    }

    @Test
    fun `buildable check - rejects when clean fails`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val executorThatFailsClean = ExecutionValidationLLMFakePromptExecutor(
            calculatorConfig.image,
            cleanFails = true
        )
        val agent = createExecutionValidationAgent(
            executor = executorThatFailsClean,
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            codePatch = testedCodePatch,
            testPatch = failToPassAndPassToPassTestPatch,
            baseCommit = BASE_COMMIT,
        )

        val expectedResult = ExecutionValidationAgentResult.Rejected(
            RejectionReason.CleanFailed,
            setupCommands = mapOf("" to listOf("mvn compile")),
        )

        assertEquals(expectedResult, result)
    }

    @Test
    fun `buildable check - accepts with failToPass when build fails without patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val taskInstanceId = "calculator_buildable_check_fail_to_pass"
        // Using a patch that adds a necessary import/dependency that base commit lacks
        val codePatch = nonTestedCodePatch  // Adds product function
        val testPatch = ""

        val agent = createExecutionValidationAgent(
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatch,
            testPatch = testPatch,
            taskInstanceID = taskInstanceId,
            baseCommit = SUM_NULL_SAFE_COMMIT,  // Base without product function
        )

        assertTrue(result is ExecutionValidationAgentResult.Accepted, "Result should be accepted, but was rejected: $result")

        // Verify result contains build commands
        val totalTests = result.failToPass + result.passToPass
        assertTrue(totalTests.isNotEmpty(), "Should contain build commands")
        assertTrue(totalTests.all { it.name.contains("build_command") },
            "All entries should be build commands")
    }

    @Test
    fun `buildable check - accepts with passToPass when build succeeds without patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val taskInstanceId = "calculator_buildable_check_pass_to_pass"
        // Using base commit that already compiles fine
        val codePatch = ""
        val testPatch = passToPassTestPatch  // Just adds a test

        val agent = createExecutionValidationAgent(
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK
        )

        val result = agent.executeCalculatorDefaults(
            codePatch = codePatch,
            testPatch = testPatch,
            taskInstanceID = taskInstanceId,
            baseCommit = INITIAL_COMMIT,  // Base that builds fine
        )

        assertTrue(result is ExecutionValidationAgentResult.Accepted, "Result should be accepted, but was rejected: $result")

        // Verify result contains build commands
        val totalTests = result.failToPass + result.passToPass
        assertTrue(totalTests.isNotEmpty(), "Should contain build commands")
        assertTrue(totalTests.all { it.name.contains("build_command") },
            "All entries should be build commands")
    }


    private fun createExecutionValidationAgent(
        handler: EventHandlerConfig.() -> Unit = CustomEventHandler.create(),
        executor: PromptExecutor = fakeExecutor,
        testSuitePathExtractor: TestSuitePathExtractor = HeuristicTestSuitePathExtractor,
        testOutputClassifier: TestOutputClassifier = HeuristicTestOutputClassifier(),
        validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH
    ) = ExecutionValidationAgentImpl(
        handler = handler,
        executor = executor,
        testSuitePathExtractor = testSuitePathExtractor,
        testOutputClassifier = testOutputClassifier,
        validationStrategy = validationStrategy
    )

    private class ExecutionValidationLLMFakePromptExecutor(
        private val dockerImage: DockerImage,
        private val testCommandPrefix: String = "",
        private val setupCommand: String = "mvn compile",
        private val testCommand: (testName: String) -> String = { "mvn test -Dtest=$it" },
        // Run by the agent during setup but not reported as a setup command, so it is not replayed after the revert.
        private val unreportedPreparation: String? = null,
        private val buildFailsBeforePatch: Boolean = false,
        private val cleanFails: Boolean = false,
        private val buildFailsAfterPatch: Boolean = false,
        private val pythonTestMappings: Map<String, String> = emptyMap(),
        private val reportNoTests: Boolean = false,
        private val suitesWithoutCompilationCommand: Set<String> = emptySet(),
    ) : PromptExecutor() {

        val seenPrompts = mutableSetOf<Prompt>()
        val logger = LoggerFactory.create(ExecutionValidationLLMFakePromptExecutor::class)

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>
        ): List<Message.Response> {
            for (message in prompt.messages) {
                logger.debug { "" }
                logger.debug { message.content }
            }

            seenPrompts.add(prompt)
            return makeToolCall(prompt)
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>
        ): Flow<StreamFrame> {
            throw UnsupportedOperationException()
        }

        override suspend fun moderate(
            prompt: Prompt,
            model: LLModel
        ): ModerationResult {
            throw UnsupportedOperationException()
        }

        private suspend fun makeToolCall(prompt: Prompt): List<Tool.Call> {
            // Handle compilation loop
            if (prompt.anyMessageMatches("Compile the following test files WITHOUT running them")) {
                if (!prompt.hasRanCommand("mvn test-compile")) return commandToolCall("mvn test-compile")
                return finishWithCompilationResults(prompt)
            }

            // Handle clean build finish tool for buildable check strategy
            if (prompt.anyMessageMatches("Clean the project")) {
                if (cleanFails) {
                    return cleanBuildFinishToolCall(isRejected = true, emptyMap())
                }
                if (!prompt.hasRanCommand("mvn clean")) return commandToolCall("mvn clean")
                return cleanBuildFinishToolCall(isRejected = false, mapOf("" to listOf("mvn clean")))
            }

            if (prompt.anyMessageMatches(impossibleToSetUp) || prompt.anyMessageMatches(repositoryThatShouldNotBeSetUp))
                return environmentSetupFinishToolCall(isRejected = true, emptyMap(), emptyMap(), emptyList())
            if (!prompt.hasRanCommand(setupCommand)) return commandToolCall(setupCommand)
            if (!prompt.hasRanCommand(setJavaVersionCommand)) return commandToolCall(setJavaVersionCommand)
            if (buildFailsBeforePatch) {
                return environmentSetupFinishToolCall(isRejected = true, mapOf("" to listOf(setupCommand)), emptyMap(), emptyList())
            }
            if (unreportedPreparation != null && !prompt.hasRanCommand(unreportedPreparation)) return commandToolCall(unreportedPreparation)
            val nextTestSuiteNotRunYet = nextTestSuiteNotRunYet(prompt)
            if (nextTestSuiteNotRunYet != null) return commandToolCall(testCommand(nextTestSuiteNotRunYet))
            return finishWithAllTestSuites(prompt)
        }
        private fun Prompt.hasRanCommand(command: String) =
            messages.any { it is Tool.Call && it.content.contains(command) }

        private fun nextTestSuiteNotRunYet(prompt: Prompt): String? =
            extractTestSuitePathsFromPrompt(prompt).firstOrNull { path ->
                val testName = pathToTestSuiteName(path)
                prompt.messages.none { it is Tool.Call && it.content.contains(testCommand(testName)) }
            }?.let { pathToTestSuiteName(it) }

        private fun finishWithCompilationResults(prompt: Prompt): List<Tool.Call> {
            val compileResults = extractTestSuitePathsFromPrompt(prompt)
                .map { pathToTestSuiteName(it) }
                .filter { it !in suitesWithoutCompilationCommand }
                .map { CompileTestFinishTool.TestResult(testSuiteName = it, compilationCommand = "mvn test-compile") }
            return compileTestFinishToolCall(compileResults)
        }

        private fun finishWithAllTestSuites(prompt: Prompt): List<Tool.Call> {
            val testResults = extractTestSuitePathsFromPrompt(prompt).map { path ->
                val testName = pathToTestSuiteName(path)
                EnvironmentSetupFinishTool.TestResult(testSuiteName = testName, testCommand = testCommand(testName))
            }

            // For buildable check strategy, return buildCommands separately
            val isBUILDABLE_CHECK = prompt.anyMessageMatches("verify the build") || prompt.anyMessageMatches("buildable")
            return if (isBUILDABLE_CHECK) {
                environmentSetupFinishToolCall(
                    isRejected = buildFailsAfterPatch,
                    setupCommands = emptyMap(),
                    buildCommands = mapOf("" to listOf("mvn compile")),
                    testResults = emptyList(),
                )
            } else {
                environmentSetupFinishToolCall(
                    isRejected = false,
                    setupCommands = mapOf("" to listOf(setupCommand)),
                    buildCommands = emptyMap(),
                    testResults = if (reportNoTests) emptyList() else testResults,
                )
            }
        }

        private fun extractTestSuitePathsFromPrompt(prompt: Prompt): List<String> {
            val kotlinJavaMatches = prompt.messages.flatMap { message ->
                Regex("""- src/test/\S+\.(kt|java)""").findAll(message.content).map { it.value }.toList()
            }.distinct()
            if (pythonTestMappings.isEmpty()) return kotlinJavaMatches
            val pythonMatches = prompt.messages.flatMap { message ->
                Regex("""- \S+\.py""").findAll(message.content).map { it.value.removePrefix("- ") }.toList()
            }.distinct()
            return kotlinJavaMatches + pythonMatches
        }

        private fun pathToTestSuiteName(path: String): String = when {
            path.endsWith(".kt") -> path.substringAfterLast('/').dropLast(".kt".length)
            path.endsWith(".java") -> path.substringAfterLast('/').dropLast(".java".length)
            path.endsWith(".py") -> pythonTestMappings[path.substringAfterLast('/')]
                ?: path.substringAfterLast('/').dropLast(".py".length)
            else -> path.substringAfterLast('/')
        }

        private fun environmentSetupFinishToolCall(
            isRejected: Boolean,
            setupCommands: Map<String, List<String>>,
            buildCommands: Map<String, List<String>> = emptyMap(),
            testResults: List<EnvironmentSetupFinishTool.TestResult>,
        ): List<Tool.Call> {
            val args = EnvironmentSetupFinishTool.Result(
                isRejected = isRejected,
                setupCommands = setupCommands,
                buildCommands = buildCommands,
                testResults = testResults,
            )
            return createToolCallList(EnvironmentSetupFinishTool, args)
        }

        private fun cleanBuildFinishToolCall(
            isRejected: Boolean,
            cleanCommands: Map<String, List<String>>,
        ): List<Tool.Call> {
            val args = CleanBuildFinishTool.Result(
                isRejected = isRejected,
                cleanCommands = cleanCommands,
            )
            return createToolCallList(CleanBuildFinishTool, args)
        }

        private fun compileTestFinishToolCall(
            compileResults: List<CompileTestFinishTool.TestResult>,
        ): List<Tool.Call> {
            val args = CompileTestFinishTool.Result(
                compileCommands = compileResults,
            )
            return createToolCallList(CompileTestFinishTool, args)
        }

        private suspend fun commandToolCall(command: String): List<Tool.Call> {
            val tool = DockerCommandExecutor(mockk())
            val prefixedCommand = if (testCommandPrefix.isNotEmpty()) "$testCommandPrefix $command" else command
            val args = DockerCommandExecutor.Args(
                command = prefixedCommand,
                workingDirectory = dockerImage.getWorkingDirectory(),
            )

            return createToolCallList(tool, args)
        }

        private inline fun <reified A> createToolCallList(tool: CoreTool<A, *>, args: A): List<Tool.Call> {
            return listOf(
                Tool.Call(
                    id = null,
                    tool = tool.name,
                    content = Json.encodeToString(args),
                    metaInfo = ResponseMetaInfo.create(Clock.System)
                )
            )
        }

        fun assertShown(
            messageMatcher: String,
        ) {
            assertTrue(
                seenPrompts.any { prompt ->
                    prompt.anyMessageMatches(messageMatcher)
                },
                "expected $messageMatcher to have appeared in prompts"
            )
        }

        override fun close() {
            // No-op
        }
    }

    companion object {
        private const val setJavaVersionCommand = "sdk default java 17.0.11-tem"
        private const val repositoryThatShouldNotBeSetUp = "do_not_set_up"
        private const val impossibleToSetUp = "impossible_setup"
        private const val MAVEN_GOALS_LOG = "/tmp/maven-goals.log"
    }

    suspend fun ExecutionValidationAgent.executeCalculatorDefaults(
        repository: String = "/root/calculator",
        version: String = "0.1",
        codePatch: String = nonTestedCodePatch,
        testPatch: String = passToPassTestPatch,
        taskInstanceID: String = "",
        repositoryUrl: String = "/root/calculator",
        baseCommit: String = INITIAL_COMMIT,
        setupCommands: Map<String, List<String>>? = null,
        container: DockerContainer? = null,
    ): ExecutionValidationAgentResult {
        val finalContainer = container ?: containerService.startContainerWithNewProject(
            dockerConfig = calculatorConfig,
            repositoryUrl = repositoryUrl,
            commitHash = baseCommit,
        )
        val taskBuilder = SWETaskBuilder(
            owner = "calculator",
            repoName = "calculator",
            changeId = taskInstanceID,
            instanceId = taskInstanceID,
            repository = RepositoryBuilder(
                owner = "calculator",
                name = "calculator",
                fullName = repository,
                version = version,
            ),
            codeChange = CodeChangeBuilder(
                changeId = taskInstanceID,
                codePatch = codePatch,
                testPatch = testPatch,
            ),
        )
        return execute(
            container = finalContainer,
            taskBuilder = taskBuilder,
            setupCommands = setupCommands,
        )
    }
}


private val pythonCodePatch = """
    diff --git a/main.py b/main.py
    new file mode 100644
    index 0000000..e69de29
    --- /dev/null
    +++ b/main.py
    @@ -0,0 +1,2 @@
    +def sum(a, b):
    +    return a + b
    \ No newline at end of file
""".trimIndent()

private val pythonTestPatch = """
    diff --git a/test_main.py b/test_main.py
    new file mode 100644
    index 0000000..e69de29
    --- /dev/null
    +++ b/test_main.py
    @@ -0,0 +1,5 @@
    +import unittest
    +from main import sum
    +class TestMain(unittest.TestCase):
    +    def test_sum(self):
    +        self.assertEqual(sum(1, 2), 3)
    \ No newline at end of file
""".trimIndent()

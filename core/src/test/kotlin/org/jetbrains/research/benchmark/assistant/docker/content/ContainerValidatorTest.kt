package org.jetbrains.research.benchmark.assistant.docker.content

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.execution.BaseImage
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.BASE_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.COMMIT_WITHOUT_PRODUCT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.codePatchBreakingSum
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.failToPassAndPassToPassTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.ineffectiveCodePatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.testedCodePatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.uncompilableTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.applyAndRevertPatches
import org.jetbrains.research.benchmark.assistant.testutils.serviceContainers
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Tag("docker")
@Execution(ExecutionMode.CONCURRENT)
class ContainerValidatorTest {

    private val containerService = DockerContainerService()

    // Container B has a service of its own, so that its leftovers can be told apart from container A.
    private val containerBServiceId = "container-validator-test-${UUID.randomUUID()}"
    private val containerBService = DockerContainerService(containerServiceId = containerBServiceId)
    private val calculatorConfig = DockerRuntimeConfigs.calculatorConfig
    private val validator = ContainerValidator(HeuristicTestOutputClassifier())
    private val generator = DockerfileContentGenerator(
        healthCheckPath = "/tmp/project-setup-complete",
        projectSetupInitiationPath = "/usr/local/bin/project-setup-init.sh",
    )

    @AfterEach
    fun cleanUp() = runTest {
        containerService.removeOwnContainers()
        containerBService.removeOwnContainers()
    }

    @Test
    fun `validate returns false when Dockerfile fails to build`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val result = performValidation(
            instanceId = "container-validator-invalid-dockerfile",
            acceptedResult = acceptedResult(failToPass = listOf(productTest), passToPass = listOf(sumTest)),
            testPatch = failToPassAndPassToPassTestPatch,
            codePatch = testedCodePatch,
            editDockerfile = { it.replace(SHELL_INSTRUCTION, "$SHELL_INSTRUCTION\nRUN false") },
        )

        assertIs<InvalidDockerfile>(result)
        assertTrue(result.logs.any { "did not complete successfully" in it }, "Expected the image build to fail, logs: ${result.logs}")
    }

    @Test
    fun `validate returns false when a fail-to-pass test already passes before the code patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val result = performValidation(
            instanceId = "container-validator-f2p-already-passing",
            acceptedResult = acceptedResult(failToPass = listOf(sumTest), passToPass = emptyList()),
            testPatch = failToPassAndPassToPassTestPatch,
            codePatch = testedCodePatch,
            postPatchSetupCommand = "mvn compile"
        )

        assertRejectedWith(result, "Test SumTest is expected to fail before code patch")
    }

    @Test
    fun `validate returns false when the code patch does not fix the fail-to-pass test`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val result = performValidation(
            instanceId = "container-validator-ineffective-code-patch",
            acceptedResult = acceptedResult(failToPass = listOf(productTest), passToPass = listOf(sumTest)),
            testPatch = failToPassAndPassToPassTestPatch,
            codePatch = ineffectiveCodePatch,
            postPatchSetupCommand = "mvn compile"
        )

        assertRejectedWith(result, "Test ProductTest is expected to pass after code patch application")
    }

    @Test
    fun `validate returns false when the code patch breaks a pass-to-pass test`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val result = performValidation(
            instanceId = "container-validator-p2p-regression",
            acceptedResult = acceptedResult(failToPass = listOf(productTest), passToPass = listOf(sumTest)),
            testPatch = failToPassAndPassToPassTestPatch,
            codePatch = codePatchBreakingSum,
            postPatchSetupCommand = "mvn compile"
        )

        assertRejectedWith(result, "Test SumTest is expected to pass after code patch application")
    }

    @Test
    fun `validate returns false when test patch fails to compile`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val acceptedResult = ExecutionValidationAgentResult.Accepted(
            failToPass = listOf(TestSuite(
                name = "SumTest",
                executionCommand = "mvn test -Dtest=SumTest",
                testCompilationCommand = "mvn test-compile"
            )),
            passToPass = emptyList(),
            setupCommands = emptyMap(),
        )

        val result = performValidation(
            instanceId = "container-validator-uncompilable-test",
            acceptedResult = acceptedResult,
            testPatch = uncompilableTestPatch,
            commitHash = COMMIT_WITHOUT_PRODUCT
        )

        assertIs<InvalidDockerfile>(result, "Expected validate() to return false for uncompilable test patch")
        assertEquals(emptyList(), serviceContainers(containerBServiceId), "Container B was left running after the rejection")
    }

    private suspend fun performValidation(
        instanceId: String,
        acceptedResult: ExecutionValidationAgentResult.Accepted,
        testPatch: String? = null,
        codePatch: String? = null,
        commitHash: String = BASE_COMMIT,
        postPatchSetupCommand: String? = null,
        editDockerfile: (String) -> String = { it },
    ): ValidatedDockerfile {
        val container = containerService.startContainerWithNewProject(
            dockerConfig = calculatorConfig,
            repositoryUrl = "/root/calculator",
            commitHash = commitHash,
        )

        container.applyAndRevertPatches(testPatch, codePatch)

        postPatchSetupCommand?.let { container.run(it) }

        val baseImage = BaseImage.of(DockerImage.fromTag(calculatorConfig.image.tag))
        val report = ExecutionValidationRuntimeReport(
            acceptedResult.failToPass, acceptedResult.passToPass, container.actions, baseImage, acceptedResult.setupCommands,
        )
        val generated = generator.generate(report).let { original ->
            val edited = editDockerfile(original.dockerFileContent)
            if (edited == original.dockerFileContent) original else GeneratedDockerfile.fromDockerfileString(edited)
        }

        return validator.validate(
            tests = report.tests,
            actions = container.actions,
            containerService = containerBService,
            generated = generated,
            instanceId = instanceId,
        )
    }

    private fun acceptedResult(failToPass: List<TestSuite>, passToPass: List<TestSuite>) =
        ExecutionValidationAgentResult.Accepted(
            failToPass = failToPass,
            passToPass = passToPass,
            setupCommands = mapOf("" to listOf("mvn compile")),
        )

    private suspend fun assertRejectedWith(result: ValidatedDockerfile, reason: String) {
        assertIs<InvalidDockerfile>(result)
        assertTrue(result.logs.any { it.contains(reason) }, "Expected a log containing \"$reason\", logs: ${result.logs}")
        assertEquals(emptyList(), serviceContainers(containerBServiceId), "Container B was left running after the rejection")
    }

    private companion object {
        const val SHELL_INSTRUCTION = """SHELL ["/bin/bash", "-c"]"""
        val productTest = TestSuite("ProductTest", "mvn test -Dtest=ProductTest", "mvn test-compile")
        val sumTest = TestSuite("SumTest", "mvn test -Dtest=SumTest", "mvn test-compile")
    }
}

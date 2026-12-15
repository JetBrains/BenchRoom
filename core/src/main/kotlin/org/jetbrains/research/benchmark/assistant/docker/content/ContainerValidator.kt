package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.PatchApplicationException
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.gitCredentialEnv
import org.jetbrains.research.benchmark.assistant.docker.action.latestPatchApplication
import org.jetbrains.research.benchmark.assistant.docker.action.postCloneCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.CommandResult
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier
import kotlin.coroutines.cancellation.CancellationException

/**
 * Validates the lifecycle of Docker-based test containers, ensuring the proper execution of commands,
 * validation of test outputs, and handling of Docker images during the entire process.
 */
class ContainerValidator(
    private val testOutputClassifier: TestOutputClassifier,
    private val healthCheckPath: String = Const.Docker.DOCKER_HEALTH_CHECK_PATH,
) {

    private val logger = LoggerFactory.create(ContainerValidator::class)
    private val logInfo: (String) -> Unit = { logger.info { it } }

    suspend fun validate(
        tests: SWETask.Tests,
        actions: List<ContainerAction>,
        containerService: DockerContainerService,
        generated: GeneratedDockerfile,
        instanceId: String,
    ): ValidatedDockerfile {
        val validationResult = ValidationResult(true, listOf())
        logger.info { "Validating docker file content" }

        validationResult.runSteps(logInfo,
            step { staticCheck(generated, actions) },
            step { buildDockerImage(containerService, generated.dockerFileContent, imageTag(instanceId), actions.gitCredentialEnv()) },
        )
        if (!validationResult.valid) return InvalidDockerfile(generated.dockerFileContent, validationResult.logs)

        val container = try {
            containerService.startValidationContainer(imageTag(instanceId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error { "Failed to run Docker container: ${e.message}" }
            validationResult.merge(ValidationResult(false, listOfNotNull(e.message?.trim())))
            return InvalidDockerfile(generated.dockerFileContent, validationResult.logs)
        }
        logger.info { "Container ${container.id} is running ..." }
        validationResult.merge(ValidationResult(true, listOf("Container is running.")))

        try {
            return validateInContainer(container, tests, actions, generated, validationResult)
        } finally {
            withContext(NonCancellable) { container.remove() }
        }
    }

    private fun imageTag(instanceId: String) = "dockerfile-validation-${instanceId.lowercase()}:latest"

    private suspend fun validateInContainer(
        container: DockerContainer,
        tests: SWETask.Tests,
        actions: List<ContainerAction>,
        generated: GeneratedDockerfile,
        validationResult: ValidationResult,
    ): ValidatedDockerfile {
        validationResult.runSteps(logInfo,
            step { waitUntilContainerIsHealthy(container) },
            step { applyPatch(container, isTest = true, actions) },
            step("Compiling tests before code patch application...") {
                (tests.failToPass + tests.passToPass).allCompiling(container)
            },
            step("Running failing tests before code patch application...") {
                tests.failToPass.allFailing(container)
            },
            step("Running passing tests before code patch application...") {
                tests.passToPass.allPassing(container, "before code patch application")
            },
            step { applyPatch(container, isTest = false, actions) },
            step("Running failing tests after code patch application...") {
                tests.failToPass.allPassing(container, "after code patch application")
            },
            step("Running passing tests after code patch application...") {
                tests.passToPass.allPassing(container, "after code patch application")
            },
        )
        if (!validationResult.valid) return InvalidDockerfile(generated.dockerFileContent, validationResult.logs)
        return ValidDockerfile(generated.dockerFileContent)
    }

    /**
     * Performs a static validation check on a generated Dockerfile and its corresponding execution commands.
     *
     * This method ensures that:
     * - Certain expected commands for specified command types are present in the Dockerfile's init script.
     * - The init script has the correct required trailing lines.
     *
     * Returns a validation result indicating success or failure, along with log messages providing detailed
     * information about the validation process.
     *
     * @param generated The generated Dockerfile to validate, which includes the Dockerfile content and init script.
     * @param executionCommandsPerType A map where keys represent different command types and values are lists of
     *        commands associated with those types, used to validate against the init script.
     * @return A [ValidationResult] indicating whether the validation succeeded, plus messages/logs describing
     *         the results and errors encountered (if any).
     */
    private fun staticCheck(
        generated: GeneratedDockerfile,
        actions: List<ContainerAction>,
    ): ValidationResult {
        val initScript = generated.initScript
            ?: return ValidationResult(false, listOf("Init script not found in Dockerfile"))

        val commandsToCheck = actions.postCloneCommands()

        val commandStats = commandsToCheck.joinToString("\n") { cmd ->
            val state = if (cmd in initScript) "present" else "missing"
            "Command $cmd: $state"
        }
        val allPresent = commandsToCheck.all { cmd -> cmd in initScript }

        val expectedTail = listOf("touch $healthCheckPath", "exec \"\$@\"")
        val actualTail = initScript.lines().takeLast(expectedTail.size)
        val tailValid = actualTail == expectedTail
        val tailLog = if (tailValid) {
            "script tail check passed!Expected last lines are present: $expectedTail"
        } else {
            "script tail check failed! Expected last lines: $expectedTail, but got: $actualTail"
        }

        return if (allPresent && tailValid) {
            ValidationResult(true, listOf("static dockerfile check passed!\n$commandStats", tailLog))
        } else {
            ValidationResult(false, listOf("static dockerfile check failed! All following commands should be present in the script:\n$commandStats", tailLog))
        }
    }

    private suspend fun buildDockerImage(
        containerService: DockerContainerService,
        dockerFileContent: String,
        imageTag: String,
        secretEnv: List<String>,
    ): ValidationResult {
        logger.info { "Building docker image from the Dockerfile" }
        val result = containerService.buildImage(dockerFileContent, imageTag, secretEnv)
        if (result.exitCode != 0) {
            val log = if (result.stderr.trim().isNotEmpty()) {
                result.stderr.trim()
            } else {
                result.output.trim()
            }
            logger.error { "Failed to build docker image: $log" }
            return ValidationResult(false, listOf(log))
        }
        logger.info { "Image build was successful" }
        return ValidationResult(true, listOf("Image build was successful"))
    }

    private suspend fun waitUntilContainerIsHealthy(container: DockerContainer): ValidationResult =
        when (val failure = awaitHealthy(container)) {
            null -> ValidationResult(true, listOf("Container is healthy."))
            else -> ValidationResult(false, listOf(failure))
        }

    private suspend fun applyPatch(
        container: DockerContainer,
        isTest: Boolean,
        actions: List<ContainerAction>,
    ): ValidationResult {
        // These names end up in the validation logs that the repairer reads.
        val commandType = if (isTest) "TEST_PATCH_APPLICATION" else "CODE_PATCH_APPLICATION"
        try {
            actions.latestPatchApplication(isTest)?.let { container.applyPatch(it.patch, isTest) }
        } catch (e: PatchApplicationException) {
            logger.warning { "$commandType failed: ${e.message}" }
            return ValidationResult(false, listOf("$commandType failed: ${e.message}"))
        }
        logger.info { "$commandType was successful" }
        return ValidationResult(true, listOf("$commandType was successful"))
    }

    private suspend fun List<TestSuite>.allCompiling(container: DockerContainer): ValidationResult {
        val failedTests = mutableListOf<String>()
        val errorLogs = mutableListOf<String>()
        val testsByCompilationCommand = this
            .filter { it.testCompilationCommand != null }
            .groupBy { it.testCompilationCommand!! }

        for ((compilationCommand, testsForCommand) in testsByCompilationCommand) {
            val result = runInContainer(container, commands = listOf(compilationCommand))
            if (result.exitCode != 0) {
                val errorMsg = "Compilation failed for command: $compilationCommand. Error: ${result.stderr}"
                logger.error { errorMsg }
                errorLogs.add(errorMsg)
                for (test in testsForCommand) {
                    logger.error { "Test ${test.name} failed to compile because of the compilation command failure" }
                    failedTests.add(test.name)
                }
            }
        }

        return if (failedTests.isEmpty()) {
            ValidationResult(true, listOf("All tests are compiled successfully"))
        } else {
            ValidationResult(
                valid = false,
                logs = listOf("Test compilation failed for: ${failedTests.joinToString(", ")}\n") + errorLogs
            )
        }
    }

    private suspend fun List<TestSuite>.allFailing(container: DockerContainer): ValidationResult {
        for (test in this) {
            val result = runTest(test, container)
            if (result != TestOutput.FAILING) {
                return ValidationResult(false, listOf("Test ${test.name} is expected to fail before code patch, but the test execution output is ${result.name}"))
            }
        }
        return ValidationResult(true, listOf("All F2P tests ${this.map { it.name }} are failing before code patch application (expected behavior)"))
    }


    private suspend fun List<TestSuite>.allPassing(container: DockerContainer, context: String): ValidationResult {
        for (test in this) {
            val result = runTest(test, container)
            if (result != TestOutput.PASSING) {
                return ValidationResult(false, listOf("Test ${test.name} is expected to pass $context, but the test execution output is ${result.name}"))
            }
        }
        return ValidationResult(true, listOf("All tests ${this.map { it.name }} are passing $context (expected behavior)"))
    }

    private suspend fun runTest(tests: TestSuite, container: DockerContainer): TestOutput {
        logger.info { "Running ${tests.executionCommand}" }
        val result = runInContainer(container, listOf(tests.executionCommand!!))
        val testOutput = """
            # STDOUT:
            ${result.output}
            # STDERR:
            ${result.stderr}
        """.trimIndent()
        return testOutputClassifier.classify(testOutput).also { classifierResult ->
            logger.info {
                """
                *** Test Output ***
                ${testOutput.lines().takeLast(5).joinToString("\n")}
                Classification Result: ${classifierResult.name}
                """.trimIndent()
            }
        }
    }

    private suspend fun runInContainer(container: DockerContainer, commands: List<String>): CommandResult =
        container.runScript(commands.joinToString("\n"))
}

sealed class ValidatedDockerfile {
    abstract val content: String
}

data class ValidDockerfile(
    override val content: String,
) : ValidatedDockerfile()

data class InvalidDockerfile(
    override val content: String,
    val logs: List<String>,
) : ValidatedDockerfile()

private class ValidationResult(var valid: Boolean, var logs: List<String>) {
    fun merge(other: ValidationResult) {
        valid = valid && other.valid
        logs += other.logs
    }

    suspend fun runSteps(
        log: (String) -> Unit = {},
        vararg steps: ValidationStep,
    ) {
        for (s in steps) {
            if (!valid) return
            if (s.message.isNotEmpty()) {
                log(s.message)
                logs += s.message
            }
            merge(s.action())
        }
    }
}

private class ValidationStep(
    val message: String,
    val action: suspend () -> ValidationResult,
)

private fun step(message: String = "", action: suspend () -> ValidationResult) =
    ValidationStep(message, action)

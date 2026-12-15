package org.jetbrains.research.benchmark.assistant.common.harbor

import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask.ProblemContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.util.isDiffHeader
import org.jetbrains.research.benchmark.assistant.common.util.parseDiffHeaderPaths

/** A file of a Harbor task directory, at the `/`-separated [path] relative to that directory. */
data class HarborFile(val path: String, val content: String)

// Here rather than in :core so both producers lay a task out the same way: the pipeline writing it
// to disk and the orchestrator streaming it into a download.
object HarborTaskRenderer {

    /**
     * Throws [IllegalStateException] when [task] cannot be a Harbor task: it has no environment, a
     * test suite has no execution command, or its test patch is malformed.
     */
    fun render(task: SWETask): List<HarborFile> {
        val environment = checkNotNull(task.repository.environment) { "The task has no environment (Dockerfile)" }
        return instructionAndHints(task.problemContext) +
            taskToml(environment, task.problemContext.tags) +
            environmentFiles(environment) +
            testFiles(task.tests, task.codeChange.testPatch) +
            solutionFiles(task.codeChange.codePatch)
    }

    private fun instructionAndHints(problemContext: ProblemContext): List<HarborFile> = listOfNotNull(
        HarborFile("instruction.md", problemContext.problemStatement),
        problemContext.hintsText?.let { HarborFile("hints.md", it) },
    )

    private fun taskToml(env: Environment, tags: Set<String>?): HarborFile {
        val content = if (env.imageUrl != null) {
            HarborTemplateRenderer.renderToml("template-task.toml", mapOf("IMAGE_URL" to env.imageUrl, "TAGS" to tags))
        } else {
            HarborTemplateRenderer.renderToml("template-task-no-image.toml", mapOf("TAGS" to tags))
        }
        return HarborFile("task.toml", content)
    }

    private fun environmentFiles(env: Environment): List<HarborFile> =
        dockerfiles(env) + HarborFile("environment/docker-compose.yaml", HarborTemplateRenderer.renderBash("template-docker-compose.yaml"))

    // With a pushed image the task runs from it, and the Dockerfile that built it is kept for debugging.
    private fun dockerfiles(env: Environment): List<HarborFile> {
        val imageUrl = env.imageUrl ?: return listOf(HarborFile("environment/Dockerfile", env.dockerFileContent))
        return listOf(
            HarborFile("environment/Dockerfile", HarborTemplateRenderer.renderBash("template-Dockerfile", mapOf("IMAGE_URL" to imageUrl))),
            HarborFile("environment/debug/Dockerfile", env.dockerFileContent),
        )
    }

    private fun testFiles(tests: SWETask.Tests, testPatch: String): List<HarborFile> {
        val missingCommands = (tests.failToPass + tests.passToPass).filter { it.executionCommand == null }.map { it.name }
        check(missingCommands.isEmpty()) { "No execution command for the test suites $missingCommands" }
        val testScript = HarborTemplateRenderer.renderBash("template-test.sh", mapOf(
            "TEST_FILES" to patchedFiles(testPatch),
            "FAIL_TO_PASS_CMDS" to executionCommands(tests.failToPass),
            "PASS_TO_PASS_CMDS" to executionCommands(tests.passToPass),
        ))
        return listOf(
            HarborFile("tests/test.sh", testScript),
            HarborFile("tests/test_patch.diff", testPatch),
        )
    }

    private fun executionCommands(suites: List<TestSuite>): List<String> = suites.map { it.executionCommand!! }

    private fun patchedFiles(patch: String): List<String> =
        patch.lineSequence()
            .filter(::isDiffHeader)
            .flatMap { parseDiffHeaderPaths(it).toList() }
            .filter { it != "/dev/null" }
            .distinct()
            .toList()

    private fun solutionFiles(codePatch: String): List<HarborFile> = listOf(
        HarborFile("solution/solve.sh", HarborTemplateRenderer.renderBash("template-solve.sh")),
        HarborFile("solution/code_patch.diff", codePatch),
    )
}

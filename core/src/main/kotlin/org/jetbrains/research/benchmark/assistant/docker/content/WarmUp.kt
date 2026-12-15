package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.testoutput.BuildProgress
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier
import kotlin.time.Duration
import kotlin.time.TimeSource

private val logger = LoggerFactory.createFileLogger()

/** What one warm-up command did. Whether that fails the bake is [warmUpVerdict]'s to decide. */
internal enum class WarmUpOutcome {
    OK,
    TIMEOUT,
    NO_TESTS,
    TESTS_RAN,
    COMPILE_FAILED,
    RESOLUTION_FAILED,
    BUILD_FAILED,
}

/** @param toolOutcome the build tool's own reading of a failed command's output, ahead of [classifier]'s */
internal fun warmUpOutcome(
    exitCode: Int,
    timedOut: Boolean,
    output: String,
    classifier: TestOutputClassifier,
    toolOutcome: (output: String) -> WarmUpOutcome? = { null },
): WarmUpOutcome {
    if (timedOut) return WarmUpOutcome.TIMEOUT
    if (exitCode == 0) return WarmUpOutcome.OK
    toolOutcome(output)?.let { return it }
    return when (classifier.buildProgress(output)) {
        BuildProgress.NO_TESTS_RAN -> WarmUpOutcome.NO_TESTS
        BuildProgress.TESTS_RAN -> WarmUpOutcome.TESTS_RAN
        BuildProgress.COMPILE_FAILED -> WarmUpOutcome.COMPILE_FAILED
        BuildProgress.RESOLUTION_FAILED -> WarmUpOutcome.RESOLUTION_FAILED
        null -> WarmUpOutcome.BUILD_FAILED
    }
}

internal class WarmUpVerdict(val failsBake: Boolean, val explanation: String)

/**
 * The warm-up only fills the caches, so what matters is whether the build got as far as resolving and compiling:
 * if it did, failing or missing tests are expected at the base commit; if it did not, the image would be useless.
 */
internal fun warmUpVerdict(outcome: WarmUpOutcome): WarmUpVerdict = when (outcome) {
    WarmUpOutcome.OK -> WarmUpVerdict(failsBake = false, explanation = "")
    WarmUpOutcome.TIMEOUT -> WarmUpVerdict(failsBake = true, explanation = "the command did not finish, so the image would be half-warmed")
    WarmUpOutcome.NO_TESTS -> WarmUpVerdict(failsBake = false, explanation = "the test is added by the test patch; compile and resolve are done")
    WarmUpOutcome.TESTS_RAN -> WarmUpVerdict(failsBake = false, explanation = "tests ran; compile and resolve already succeeded")
    WarmUpOutcome.COMPILE_FAILED -> WarmUpVerdict(
        failsBake = false,
        explanation = "a compile task failed, but the build reached the task graph or reactor: configuration and " +
            "dependency resolution completed, so the cache and the upstream modules are warm",
    )
    WarmUpOutcome.RESOLUTION_FAILED -> WarmUpVerdict(
        failsBake = true,
        explanation = "dependency resolution failed: an artifact could not be fetched, so nothing downstream of it " +
            "was compiled or cached",
    )
    WarmUpOutcome.BUILD_FAILED -> WarmUpVerdict(
        failsBake = true,
        explanation = "the build failed before running any test: configuration or dependency resolution died, so " +
            "nothing was compiled, resolved or downloaded",
    )
}

internal data class WarmUpRun(val source: String, val command: String, val outcome: WarmUpOutcome, val elapsed: Duration)

/**
 * Runs the task's F2P and then P2P commands verbatim,
 * filter included, at the base commit, once each. A test filter limits which tests run, not what compiles,
 * so the module's test sources still compile and its test classpath still resolves.
 */
internal suspend fun warmUp(
    container: DockerContainer,
    containerService: DockerContainerService,
    tests: SWETask.Tests,
    workDir: String,
    timeout: Duration,
    classifier: TestOutputClassifier,
    env: Map<String, String> = emptyMap(),
    toolOutcome: (command: String, output: String) -> WarmUpOutcome? = { _, _ -> null },
): List<WarmUpRun> {
    val entries = tests.failToPass.mapNotNull { it.executionCommand }.map { "F2P" to it } +
        tests.passToPass.mapNotNull { it.executionCommand }.map { "P2P" to it }
    logger.info { "Warm-up: ${entries.size} command(s), run from $workDir at the base commit, ${timeout} each" }

    val seen = mutableSetOf<String>()
    val runs = mutableListOf<WarmUpRun>()
    for ((source, raw) in entries) {
        val command = raw.trim()
        if (!seen.add(command)) {
            logger.info { "  $source: skipped, identical to an earlier command: $command" }
            continue
        }
        logger.info { "  $source: executing $command" }
        val start = TimeSource.Monotonic.markNow()
        // On IO, so the timeout is real time also on a test dispatcher. A command that times out keeps running in
        // the container; the bake fails and the container is removed anyway.
        val result = withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeout) {
                containerService.runScriptInContainer(container, "set -o pipefail\ncd $workDir\n$command\n", shell = DockerContainerService.Shell.STDIN, env = env)
            }
        }
        val outcome = warmUpOutcome(
            exitCode = result?.exitCode ?: -1,
            timedOut = result == null,
            output = result?.output.orEmpty(),
            classifier = classifier,
            toolOutcome = { toolOutcome(command, it) },
        )
        val run = WarmUpRun(source, command, outcome, start.elapsedNow())
        runs += run
        logger.info {
            val verdict = warmUpVerdict(outcome)
            val label = if (verdict.failsBake) "FATAL" else "non-fatal"
            "  $source: ${outcome.name} after ${run.elapsed.inWholeSeconds}s" +
                (if (verdict.explanation.isEmpty()) "" else " [$label: ${verdict.explanation}]")
        }
        if (result != null && result.exitCode != 0) {
            logger.info { result.output.trim().lines().takeLast(12).joinToString("\n") { "    | $it" } }
        }
    }
    return runs
}

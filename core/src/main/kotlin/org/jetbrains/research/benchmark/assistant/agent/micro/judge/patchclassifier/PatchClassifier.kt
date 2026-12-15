package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

interface PatchClassifier {
    suspend fun splitPatch(diff: String): ExtractedPatches
}

internal object HeuristicPatchClassifier: PatchClassifier {
    override suspend fun splitPatch(diff: String): ExtractedPatches {
        val (testPatch, codePatch) = PatchParser.parseFilePatches(diff)
            .map { filePatch ->
                 filePatch.diff to isTestHeuristic(filePatch.newPath)
            }
            .partition { it.second }

        return ExtractedPatches(
            codePatch = appendNewLineIfRequired(codePatch.joinToString("\n") { it.first }),
            testPatch = appendNewLineIfRequired(testPatch.joinToString("\n") { it.first })
        )
    }
}

/**
 * The `PatchClassifier` class is a specialized agent designed to classify unified diffs based on whether
 * they modify test logic or test-related resources.
 * This classifier first tries to perform the classification using AI.
 * If it is not successful after the given maxRepeat, it goes for a non-Ai fallback solution.
 * If every file comes out as test, the files whose path looks like code are asked once more (see [reevaluateAllTests]).
 *
 * @param handler Configuration for the associated event handling.
 * @param executor Executor to perform LLM-based prompt processing.
 * @param maxRepeat Maximum number of retry attempts for classifying a patch within the default logic.
 */
class AIPatchClassifier internal constructor(
    private val classify: suspend (FilePatch) -> Boolean,
    private val reevaluate: suspend (FilePatch, otherPaths: List<String>) -> Boolean,
): PatchClassifier {

    constructor(
        handler: EventHandlerConfig.() -> Unit,
        executor: PromptExecutor,
        maxRepeat: Int = 3,
    ) : this(
        classify = { getIsTestPatchClassifierCompositeJudge(handler, executor).evaluate(it) },
        reevaluate = { patch, otherPaths ->
            IsTestPatchClassifier(handler, executor, JudgeModel(BenchRoomModels.GPT4_1MiniWithFallback.llModel), maxRepeat)
                .isTestOnReevaluation(patch, otherPaths)
        },
    )

    /**
     * Splits a unified diff input into two distinct patches: one containing changes related to test files
     * and another containing changes related to code files.
     *
     * @param diff The unified diff string representing changes across multiple files.
     * The diff is parsed and classified into test and code categories.
     * @return An `ExtractedPatches` instance containing `testPatch` for changes in test files
     * and `codePatch` for changes in code files.
     */
    override suspend fun splitPatch(diff: String): ExtractedPatches = coroutineScope {
        val patches = PatchParser.parseFilePatches(diff)
        val isTest = patches.map { filePatch -> async { classify(filePatch) } }.awaitAll().toMutableList()
        if (patches.isNotEmpty() && isTest.all { it }) reevaluateAllTests(patches, isTest)
        val (testPatch, codePatch) = patches.zip(isTest).partition { it.second }            // true → test, false → code

        ExtractedPatches(
            codePatch = appendNewLineIfRequired(codePatch.joinToString("\n") { it.first.diff }),
            testPatch = appendNewLineIfRequired(testPatch.joinToString("\n") { it.first.diff })
        )
    }

    /**
     * Every file was classified as test, which would leave an empty code patch: the task's tests then pass before the
     * fix and validation rejects it after a full run. The files whose path looks like code ([isTestHeuristic]) are
     * asked again with that context; the ones the path marks as tests keep their answer.
     */
    private suspend fun reevaluateAllTests(patches: List<FilePatch>, isTest: MutableList<Boolean>) = coroutineScope {
        val candidates = patches.indices.filter { !isTestHeuristic(patches[it].newPath) }
        if (candidates.isEmpty()) {
            logger.warning { "Every file of the code change is a test, also by its path: the code patch is empty (${patches.joinToString { it.newPath }})" }
            return@coroutineScope
        }
        val answers = candidates.map { i ->
            async { reevaluate(patches[i], patches.filterIndexed { j, _ -> j != i }.map { it.newPath }) }
        }.awaitAll()
        candidates.zip(answers).forEach { (i, test) -> isTest[i] = test }
        val moved = candidates.filterIndexed { k, _ -> !answers[k] }.map { patches[it].newPath }
        if (moved.isEmpty()) {
            logger.warning { "Every file of the code change is a test, also after reevaluating ${candidates.size}: the code patch is empty (${patches.joinToString { it.newPath }})" }
        } else {
            logger.info { "Every file of the code change was classified as test; reevaluated as code: ${moved.joinToString()}" }
        }
    }

    private companion object {
        val logger = LoggerFactory.create(AIPatchClassifier::class)
    }
}

/**
 * Appends a newline to a patch if the patch does not end with a newline. This is because `git apply` which we use
 * for applying patches in the execution validation agent, only accepts patches that end with a newline
 *
 * @param patch The patch
 * @returns the patch which ends in a newline for sure.
 */
private fun appendNewLineIfRequired(patch: String): String {
    if (patch.endsWith("\n")) return patch
    return patch + '\n'
}

@Serializable
data class DiffClassificationResult(
    @SerialName("is_test")
    val isTest: Boolean
) {
    companion object {
        val examples = listOf(
            DiffClassificationResult(isTest = true),
            DiffClassificationResult(isTest = false)
        )
    }
}

// Util functions
/**
 * Determines whether the provided file path corresponds to a test file or a test-related directory.
 *
 * @param filePath The file path to analyze for test patterns. This can include directory paths, file names, and extensions.
 * @return True if the file path matches common patterns or directory names associated with test files, otherwise false.
 */
internal fun isTestHeuristic(filePath: String): Boolean {
    val normalizedPath = filePath.replace("\\", "/").lowercase()

    return matchesTestDirectory(normalizedPath)
        || matchesTestFileName(normalizedPath)
        || matchesTestNamePattern(normalizedPath)
        || matchesTestResourcePattern(normalizedPath)
}

/**
 * Checks if the path contains common test directory markers.
 */
private fun matchesTestDirectory(normalizedPath: String): Boolean {
    val testDirs = listOf(
        "/test/", "/tests/",
        "test/", "tests/",
        "__tests__", "__test__",
        "/__tests__/", "__test__/",
        "/spec/", "/specs/",
        "spec/", "specs/",
        "__spec__", "__specs__",
        "/testing/"
    )
    return testDirs.any { normalizedPath.contains(it) }
}

/**
 * Checks if the filename ends with "test" or "tests" suffix (e.g., ExampleTest.java).
 * Excludes common English words that end in "test" (latest, contest, etc.).
 */
private fun matchesTestFileName(normalizedPath: String): Boolean {
    val fileName = normalizedPath.substringAfterLast('/')

    // Match files ending with test/tests and common extensions
    if (!fileName.matches(Regex(""".*tests?\.(java|kt|kts|py|js|ts|rb|go|cpp|c|cs)$"""))) {
        return false
    }

    val nameWithoutExt = fileName.substringBeforeLast('.')
    if (!nameWithoutExt.endsWith("test") && !nameWithoutExt.endsWith("tests")) {
        return false
    }

    // Check what comes before "test/tests"
    val beforeTest = nameWithoutExt.removeSuffix("tests").removeSuffix("test")

    // Allow files like "test.py" or "tests.py"
    if (beforeTest.isEmpty()) {
        return true
    }

    // Exclude common English words ending in "test": latest, contest, attest, detest, protest, etc.
    val commonFalsePositives = setOf("la", "con", "at", "de", "pro", "tes", "testa", "tamen")
    return beforeTest.lowercase() !in commonFalsePositives
}

/**
 * Checks if the filename matches common test file naming patterns
 * (e.g., ExampleSpec.js, test_example.py, example_test.py).
 */
private fun matchesTestNamePattern(normalizedPath: String): Boolean {
    val testNamePatterns = listOf(
        Regex(""".*specs\.(js|jsx|ts|tsx|kt|kts|groovy|scala|hs|rs)$"""),
        Regex(""".*spec\.(js|jsx|ts|tsx|kt|kts|groovy|scala|hs|rs)$"""),
        Regex(""".*testcases\.(java|kt|kts|py|js|ts|rb|go|cpp|c|cs)$"""),
        Regex(""".*testcase\.(java|kt|kts|py|js|ts|rb|go|cpp|c|cs)$"""),
        // Python test patterns: test_*.py or *_test.py
        Regex("""(^|.*/)test_.*\.py$"""),
        Regex("""(^|.*/)[^/]*_test\.py$""")
    )
    return testNamePatterns.any { it.matches(normalizedPath) }
}

/**
 * Checks if the path matches test resource patterns (e.g., test/resources files, fixtures).
 */
private fun matchesTestResourcePattern(normalizedPath: String): Boolean {
    val testResourcePatterns = listOf(
        Regex(""".*/test/resources/.*\.(json|yml|yaml|xml|csv|txt)$"""),
        Regex("""(__fixtures__|.*/__fixtures__)/.*""")
    )
    return testResourcePatterns.any { it.matches(normalizedPath) }
}

// Data classes
enum class FileChangeMode {
    ADDED,
    DELETED,
    MODIFIED,
    RENAMED
}

data class FilePatch(
    val newPath: String,
    val diff: String,
    val oldPath: String = newPath,
    val mode: FileChangeMode = FileChangeMode.MODIFIED
)

data class ExtractedPatches(
    val codePatch: String,
    val testPatch: String
)

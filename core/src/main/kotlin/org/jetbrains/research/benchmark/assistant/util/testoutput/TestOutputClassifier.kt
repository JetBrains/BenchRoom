package org.jetbrains.research.benchmark.assistant.util.testoutput

import kotlinx.serialization.Serializable

@Serializable
enum class TestOutput {
    PASSING,
    FAILING,
    ERROR,
    UNKNOWN
}

/** How far a failed build got, as the bake's warm-up asks it, in order: the first one found in the output wins. */
enum class BuildProgress {
    /** The test filter matched nothing, which happens after compiling and resolving. */
    NO_TESTS_RAN,
    TESTS_RAN,
    /** A compile task failed after configuration and dependency resolution completed. */
    COMPILE_FAILED,
    RESOLUTION_FAILED,
}

interface TestOutputClassifier {

    fun canClassify(testOutput: String): Boolean

    suspend fun classify(testOutput: String): TestOutput

    /** This build system's spelling of each [BuildProgress]. */
    val buildProgressPatterns: Map<BuildProgress, Regex> get() = emptyMap()

    /** The first [BuildProgress] whose pattern is in [testOutput], or `null` when none of them is. */
    fun buildProgress(testOutput: String): BuildProgress? =
        BuildProgress.entries.firstOrNull { buildProgressPatterns[it]?.containsMatchIn(testOutput) == true }
}
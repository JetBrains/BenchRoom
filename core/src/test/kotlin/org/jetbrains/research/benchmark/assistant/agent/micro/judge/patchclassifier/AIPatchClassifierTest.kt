package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * The split with stand-ins for the LLM judges ([classify] answers the first question, [reevaluate] the second), and
 * through the public constructor with a scripted LLM, so that the real reevaluation prompt, its answer parsing, retries
 * and path fallback run (`IsTestPatchClassifier.isTestOnReevaluation`).
 */
class AIPatchClassifierTest {

    // A production class whose name and subject are about tests, and its test
    private val code = "src/main/kotlin/org/example/TestRunner.kt"
    private val test = "src/test/kotlin/org/example/TestRunnerTest.kt"
    private val testData = "src/test/resources/runner/input.json"

    private fun fileDiff(path: String) = """
        diff --git a/$path b/$path
        index 1111111..2222222 100644
        --- a/$path
        +++ b/$path
        @@ -1 +1 @@
        -old ${path.substringAfterLast('/')}
        +new ${path.substringAfterLast('/')}
    """.trimIndent()

    private fun diff(vararg paths: String) = paths.joinToString("\n", postfix = "\n") { fileDiff(it) }

    private val reevaluated = ConcurrentHashMap<String, List<String>>()

    private fun classifier(classify: (String) -> Boolean, reevaluate: (String) -> Boolean = { false }) = AIPatchClassifier(
        classify = { classify(it.newPath) },
        reevaluate = { patch, others -> reevaluated[patch.newPath] = others; reevaluate(patch.newPath) },
    )

    @Test
    fun `a split with code and tests is not asked again`() = runTest {
        val patches = classifier(classify = { it == test }).splitPatch(diff(code, test))

        assertTrue(patches.codePatch.contains("+++ b/$code"))
        assertTrue(patches.testPatch.contains("+++ b/$test"))
        assertTrue(reevaluated.isEmpty())
    }

    @Test
    fun `everything classified as test - the file whose path looks like code is asked again and moves to the code patch`() = runTest {
        // As both files of a fix once came back as test: the code patch was empty and validation ran for nothing
        val patches = classifier(classify = { true }, reevaluate = { false }).splitPatch(diff(code, test))

        assertEquals(setOf(code), reevaluated.keys, "only the file that looks like code by its path is asked again")
        assertEquals(listOf(test), reevaluated.getValue(code), "the second question names the other files")
        assertTrue(patches.codePatch.contains("+++ b/$code"))
        assertTrue(patches.testPatch.contains("+++ b/$test"))
        assertTrue(!patches.testPatch.contains(code))
    }

    @Test
    fun `everything classified as test and confirmed on reevaluation - the code patch stays empty`() = runTest {
        val patches = classifier(classify = { true }, reevaluate = { true }).splitPatch(diff(code, test))

        assertEquals(setOf(code), reevaluated.keys)
        assertEquals("\n", patches.codePatch)
        assertTrue(patches.testPatch.contains("+++ b/$code") && patches.testPatch.contains("+++ b/$test"))
    }

    @Test
    fun `everything is a test also by its path - nothing is asked again`() = runTest {
        val patches = classifier(classify = { true }).splitPatch(diff(test, testData))

        assertTrue(reevaluated.isEmpty())
        assertEquals("\n", patches.codePatch)
    }

    @Test
    fun `several files that look like code are each asked again, and only the ones answered code move`() = runTest {
        val other = "src/main/kotlin/org/example/TestReport.kt"
        val patches = classifier(classify = { true }, reevaluate = { it == other }).splitPatch(diff(code, other, test))

        assertEquals(setOf(code, other), reevaluated.keys)
        assertTrue(patches.codePatch.contains("+++ b/$code"))
        assertTrue(!patches.codePatch.contains(other))
        assertTrue(patches.testPatch.contains("+++ b/$other") && patches.testPatch.contains("+++ b/$test"))
    }

    // --- through the public constructor, with a scripted LLM ---------------------------------------------------------

    @Test
    fun `a reevaluation answered code moves the file to the code patch, its prompt names the other files`() = runTest {
        val llm = ScriptedLLM(reevaluation = { """{"is_test": false}""" })

        val patches = AIPatchClassifier(handler = {}, executor = llm).splitPatch(diff(code, test))

        assertEquals(listOf(code), llm.reevaluatedPaths(), "asked once, for the file that looks like code by its path")
        assertTrue(llm.reevaluationInputs.single().contains("The other files of the code change: `$test`"))
        assertTrue(patches.codePatch.contains("+++ b/$code") && !patches.codePatch.contains(test))
        assertTrue(patches.testPatch.contains("+++ b/$test") && !patches.testPatch.contains(code))
    }

    @Test
    fun `a reevaluation answered test keeps the file in the test patch`() = runTest {
        val llm = ScriptedLLM(reevaluation = { """{"is_test": true}""" })

        val patches = AIPatchClassifier(handler = {}, executor = llm).splitPatch(diff(code, test))

        assertEquals(listOf(code), llm.reevaluatedPaths())
        assertEquals("\n", patches.codePatch, "the answer, not the path, decided: by its path the file is code")
        assertTrue(patches.testPatch.contains("+++ b/$code") && patches.testPatch.contains("+++ b/$test"))
    }

    @Test
    fun `malformed reevaluation answers are retried, then the path decides`() = runTest {
        val llm = ScriptedLLM(reevaluation = { "I think it is probably a test" })

        val patches = AIPatchClassifier(handler = {}, executor = llm, maxRepeat = 2).splitPatch(diff(code, test))

        assertEquals(listOf(code, code), llm.reevaluatedPaths(), "asked maxRepeat times")
        // The path heuristic says code: the file moves, as if the reevaluation had answered code
        assertTrue(patches.codePatch.contains("+++ b/$code") && !patches.codePatch.contains(test))
        assertTrue(patches.testPatch.contains("+++ b/$test") && !patches.testPatch.contains(code))
    }

    @Test
    fun `a malformed first reevaluation answer is retried and the next one decides`() = runTest {
        var answers = 0
        val llm = ScriptedLLM(reevaluation = { if (answers++ == 0) "not json" else """{"is_test": true}""" })

        val patches = AIPatchClassifier(handler = {}, executor = llm).splitPatch(diff(code, test))

        assertEquals(listOf(code, code), llm.reevaluatedPaths())
        assertEquals("\n", patches.codePatch)
    }

    /**
     * Answers the first question with test for every file, so that every split is reevaluated, and the reevaluation
     * with [reevaluation]. Any other request (the structured output fixer) gets an answer it cannot parse, so that
     * only the reevaluation's own answers can decide.
     */
    private class ScriptedLLM(private val reevaluation: () -> String) : PromptExecutor() {
        /** The question of each reevaluation request, also of each retry. */
        val reevaluationInputs: MutableList<String> = Collections.synchronizedList(mutableListOf())

        fun reevaluatedPaths(): List<String> = reevaluationInputs.map { PATH.find(it)!!.groupValues[1] }

        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): List<Message.Response> {
            val system = prompt.messages.filterIsInstance<Message.System>().joinToString("\n") { it.content }
            val answer = when {
                "reviewing an earlier decision" in system -> {
                    // A retry adds "Your response is not parsable…" to the same conversation: the question is the first
                    reevaluationInputs += prompt.messages.filterIsInstance<Message.User>().first().content
                    reevaluation()
                }
                "you are a diff classifier agent." in system -> """{"is_test": true}"""
                else -> "unparseable"
            }
            return listOf(Message.Assistant(answer, ResponseMetaInfo.create(Clock.System)))
        }

        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> =
            throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult = throw UnsupportedOperationException()

        override fun close() = Unit

        private companion object {
            val PATH = Regex("Given the file path `([^`]+)`")
        }
    }

    @Test
    fun `the paths used here are code and test by the path heuristic`() {
        assertTrue(!isTestHeuristic(code))
        assertTrue(isTestHeuristic(test))
        assertTrue(isTestHeuristic(testData))
    }
}

package org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff

import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.jetbrains.research.benchmark.assistant.util.promptexecutor.createLiteLLMPromptExecutor
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Runs the judge against the LiteLLM proxy with the newest catalog models; needs `LITELLM_API_KEY`. */
@Tag("external")
class AIDiffJudgeSmokeTest {

    private val executor = createLiteLLMPromptExecutor()

    private val bugFix = CodeChange(
        title = "Fix NPE when the config file has no entries",
        description = "Fixes #42: `ConfigLoader.load` dereferenced the first entry without checking the list.",
        diff = """
            diff --git a/src/main/kotlin/ConfigLoader.kt b/src/main/kotlin/ConfigLoader.kt
            --- a/src/main/kotlin/ConfigLoader.kt
            +++ b/src/main/kotlin/ConfigLoader.kt
            @@ -10,7 +10,7 @@ class ConfigLoader {
                 fun load(entries: List<Entry>): Config {
            -        val first = entries.first()
            -        return Config(first.name)
            +        val first = entries.firstOrNull() ?: return Config.EMPTY
            +        return Config(first.name)
                 }
             }
            diff --git a/src/test/kotlin/ConfigLoaderTest.kt b/src/test/kotlin/ConfigLoaderTest.kt
            --- a/src/test/kotlin/ConfigLoaderTest.kt
            +++ b/src/test/kotlin/ConfigLoaderTest.kt
            @@ -20,3 +20,8 @@ class ConfigLoaderTest {
            +    @Test
            +    fun `an empty config file loads as the empty config`() {
            +        assertEquals(Config.EMPTY, ConfigLoader().load(emptyList()))
            +    }
             }
        """.trimIndent(),
    )

    private fun judge(model: BenchRoomModel, criterion: String) = AIDiffJudge(
        handler = CustomEventHandler.create(),
        executor = executor,
        judgeModel = JudgeModel(model.llModel),
        criterion = criterion,
    )

    @Test
    fun `the newest models answer yes to a criterion the change meets and no to one it does not`() = runBlocking {
        val failures = mutableListOf<String>()
        for (model in listOf(BenchRoomModels.Opus5_5, BenchRoomModels.Sonnet5_5, BenchRoomModels.GPT5_6)) {
            val meets = judge(model, "Does the change fix a bug in production code and add a test for it?").evaluate(bugFix)
            val misses = judge(model, "Does the change only touch documentation?").evaluate(bugFix)
            println("${model.name}: meets -> $meets | misses -> $misses")
            if (meets !is DiffVerdict.Decided || !meets.passes) failures += "${model.name} on the met criterion: $meets"
            if (misses !is DiffVerdict.Decided || misses.passes) failures += "${model.name} on the missed criterion: $misses"
        }
        println("Cost snapshot: ${executor.cost()}")
        assertEquals(emptyList(), failures)
    }

    @Test
    fun `a decided verdict carries the model's reasoning`() = runBlocking {
        val verdict = judge(BenchRoomModels.Opus5_5, "Does the change add a null check?").evaluate(bugFix)

        println("Verdict: $verdict")
        assertIs<DiffVerdict.Decided>(verdict)
        assertTrue(verdict.reasoning.isNotBlank())
    }
}

package org.jetbrains.research.benchmark.assistant.agent

import ai.koog.prompt.dsl.Prompt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import kotlin.collections.takeLast

fun Prompt.anyMessageMatches(
    s: String,
    messagesToCheck: Int = messages.size,
): Boolean = this.messages.takeLast(messagesToCheck).any {
    it.content.contains(s)
}

suspend fun Prompt.lastTestOutput(messagesToCheck: Int = 100): TestOutput = this.messages.reversed().take(messagesToCheck)
    .mapNotNull { it.content.toToolOutputOrNull() }
    .map { HeuristicTestOutputClassifier().classify(it) }
    .lastOrNull() ?: TestOutput.UNKNOWN


fun String.toToolOutputOrNull(): String? {
    return try {
        val jsonElement = Json.parseToJsonElement(this).jsonObject
        jsonElement["output"]?.jsonPrimitive?.content
    } catch (e: Exception) {
        null
    }
}

fun Prompt.getLastTestSuitePathToExecute(): String = this.messages
    .mapNotNull { Regex("""Now, execute the test suite in [\w/]+\.[\w]+""")
        .find(it.content)?.value
    }
    .last()





package org.jetbrains.research.benchmark.assistant.common.util

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask

// Here rather than in :core so both producers agree byte for byte: the pipeline writing a file and
// the orchestrator streaming a download. Reading one off disk stays in :core (tasks/IO.kt).

@OptIn(ExperimentalSerializationApi::class)
val prettyJson = Json {
    prettyPrint = true           // Enables indentation
    prettyPrintIndent = "  "     // Optional: set indent size (default is 4 spaces)
}

inline fun <reified TaskType : SWETask> serializeTasksToString(
    tasks: List<TaskType>,
    taskSerializer: KSerializer<TaskType>
): String {
    val jsonTasks = serializeTasksToJson(tasks, taskSerializer)
    return prettyJson.encodeToString(jsonTasks).escapeNonAscii()
}

inline fun <reified TaskType : SWETask> serializeTasksToJson(
    tasks: List<TaskType>,
    taskSerializer: KSerializer<TaskType>
): JsonElement {
    val listSerializer = ListSerializer(taskSerializer)
    return Json.encodeToJsonElement(listSerializer, tasks)
}

/**
 * Escapes all non-ASCII characters in the string using Unicode escape sequences.
 *
 * Characters with a Unicode code point greater than 127 are replaced with a Unicode escape
 * in the format `\uXXXX` where `XXXX` is the 4-digit hexadecimal representation of the character's code point.
 * ASCII characters (code points 0 to 127) are left unchanged.
 *
 * @return a new string where all non-ASCII characters are replaced with their Unicode escape sequences.
 */
fun String.escapeNonAscii(): String =
    buildString {
        for (ch in this@escapeNonAscii) {
            if (ch <= '\u007f') append(ch)
            else append(String.format("\\u%04x", ch.code))
        }
    }

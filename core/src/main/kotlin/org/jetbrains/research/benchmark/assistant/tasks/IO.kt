package org.jetbrains.research.benchmark.assistant.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToString

@OptIn(InternalSerializationApi::class)
suspend inline fun <reified TaskType: SWETask> extractTasksFromFile(
    filePath: Path,
    taskSerializer: KSerializer<TaskType> = TaskType::class.serializer()
): List<TaskType> = withContext(Dispatchers.IO) {
    val text = filePath.readText()
    extractTasksFromJsonString(text, taskSerializer)
}

@OptIn(InternalSerializationApi::class)
inline fun <reified TaskType: SWETask> extractTasksFromJsonString(
    text: String,
    taskSerializer: KSerializer<TaskType>
): List<TaskType> {
    val json = Json.parseToJsonElement(text)
    return extractTasksFromJson(json, taskSerializer)
}


@OptIn(InternalSerializationApi::class)
inline fun <reified TaskType: SWETask> extractTasksFromJson(
    json: JsonElement,
    taskSerializer: KSerializer<TaskType>
): List<TaskType> {
    val listSerializer = ListSerializer(taskSerializer)
    val result = runCatching { Json.decodeFromJsonElement(listSerializer, json) }
    if (result.isSuccess) return result.getOrThrow()
    else throw DatasetNotSupportedException(result.exceptionOrNull()!!.message)
}


@OptIn(InternalSerializationApi::class)
suspend inline fun <reified TaskType : SWETask> writeTasksToJsonDataset(
    filePath: Path,
    tasks: List<TaskType>,
    serializer: KSerializer<TaskType> = TaskType::class.serializer()
) = withContext(Dispatchers.IO) {
    val result = serializeTasksToString(tasks, serializer)
    filePath.createParentDirectories()
    filePath.writeText(result)
}

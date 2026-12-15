package org.jetbrains.research.benchmark.assistant.search.stage.storage

import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.jetbrains.annotations.TestOnly
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItemSet
import org.jetbrains.research.benchmark.assistant.search.stage.LocalRunPaths
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.tasks.DatasetWriter
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromFile

class FileSystemSearchStageStorage(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val datasetPath: Path,
    private val slotPaths: Map<StageDataSlot, Path> = LocalRunPaths.slotPaths,
    private val datasetWriter: DatasetWriter
) : StageStorageBase() {

    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    private fun pathFor(slot: StageDataSlot): Path =
        requireNotNull(slotPaths[slot]) { "No path configured for slot $slot" }

    override suspend fun <T> readAllItemsInSlotInternal(
        slot: StageDataSlot,
        serializer: KSerializer<T>
    ): List<SearchItem<T>> = withContext(dispatcher) {
        val filePath = pathFor(slot)
        if (Files.exists(filePath)) {
            val deserializer = SearchItemSet.serializer(serializer)
            json.decodeFromString(deserializer, Files.readString(filePath)).items
        } else {
            emptyList()
        }
    }

    override suspend fun <T> rewriteAllItemsInSlotInternal(
        slot: StageDataSlot,
        items: List<SearchItem<T>>,
        serializer: KSerializer<T>
    ) {
        val filePath = pathFor(slot)
        withContext(dispatcher) {
            filePath.parent?.let { Files.createDirectories(it) }
            val serializer = SearchItemSet.serializer(serializer)
            Files.writeString(filePath, json.encodeToString(serializer, SearchItemSet(items)))
        }
    }

    override suspend fun saveFullTask(task: SWETask) {
        mutex.withLock {
            try {
                datasetWriter.write(task, datasetPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw DatasetWriteException(task.instanceId, e)
            }
        }
    }

    @TestOnly
    override suspend fun readSavedTasks(): List<SWETask> = withContext(dispatcher) {
        if (!Files.exists(datasetPath)) emptyList() else extractTasksFromFile<SWETask>(datasetPath)
    }
}

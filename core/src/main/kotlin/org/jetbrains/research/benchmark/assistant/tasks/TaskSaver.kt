package org.jetbrains.research.benchmark.assistant.tasks

import java.nio.file.Path
import kotlin.io.path.exists
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask


interface DatasetWriter {
    suspend fun write(task: SWETask, datasetPath: Path)
}

object JsonDatasetWriter : DatasetWriter {
    override suspend fun  write(
        task: SWETask,
        datasetPath: Path
    ) {
        val existingTasks = if (datasetPath.exists()) extractTasksFromFile<SWETask>(datasetPath) else emptyList()
        val expandedDataset = existingTasks.filter { it.instanceId != task.instanceId } + task
        val sortedDataset = expandedDataset.sorted()
        writeTasksToJsonDataset<SWETask>(datasetPath, sortedDataset)
    }
}
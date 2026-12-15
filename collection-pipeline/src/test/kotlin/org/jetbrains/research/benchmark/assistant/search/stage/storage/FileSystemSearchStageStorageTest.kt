package org.jetbrains.research.benchmark.assistant.search.stage.storage

import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.tasks.JsonDatasetWriter
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class FileSystemSearchStageStorageTest : StageStorageBaseContractTest() {

    @TempDir
    lateinit var tempDir: Path

    override fun createStorage(): StageStorageBase {
        val timestamp = System.nanoTime()
        return FileSystemSearchStageStorage(
            datasetPath = tempDir.resolve("dataset-$timestamp.json"),
            slotPaths = StageDataSlot.entries.associateWith { tempDir.resolve("${it.name.lowercase()}-$timestamp.json") },
            datasetWriter = JsonDatasetWriter,
        )
    }
}

package org.jetbrains.research.benchmark.assistant.tasks.harbor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.harbor.HarborFile
import org.jetbrains.research.benchmark.assistant.common.harbor.HarborTaskRenderer
import org.jetbrains.research.benchmark.assistant.tasks.DatasetWriter
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

object HarborTaskWriter : DatasetWriter {

    override suspend fun write(task: SWETask, datasetPath: Path) {
        val baseDir = resolveBaseDir(datasetPath)
        val taskDir = baseDir.resolve(task.instanceId)
        withContext(Dispatchers.IO) {
            check(!Files.exists(taskDir)) { "Output directory already exists: $taskDir" }
            taskDir.createDirectories()
        }
        writeFiles(taskDir, HarborTaskRenderer.render(task))
    }

    /** The directory task directories are written into: [outputPath], or its parent when it is a file. */
    suspend fun resolveBaseDir(outputPath: Path): Path = withContext(Dispatchers.IO) {
        if (Files.isRegularFile(outputPath)) {
            requireNotNull(outputPath.parent) {
                "outputPath $outputPath is a file with no parent directory"
            }
        } else {
            outputPath
        }
    }

    private suspend fun writeFiles(taskDir: Path, files: List<HarborFile>) = withContext(Dispatchers.IO) {
        for (file in files) {
            val target = taskDir.resolve(file.path)
            target.parent.createDirectories()
            target.writeText(file.content)
        }
    }
}

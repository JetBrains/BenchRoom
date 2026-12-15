package org.jetbrains.research.benchmark.assistant.dataset

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToString
import org.jetbrains.research.benchmark.assistant.tasks.DatasetWriter
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromFile
import org.jetbrains.research.benchmark.assistant.tasks.harbor.HarborTaskWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText

/*
 * The validation stages write a task to the dataset before they record it as done, so a run that stops in between
 * writes the same task again on its next run. These writers replace what is there for the task, and a write that
 * fails part way doesn't leave a truncated dataset or a partial task directory behind.
 */

object AtomicJsonDatasetWriter : DatasetWriter by atomicJsonDatasetWriter()

/** [writeFile] writes the new dataset content to its staging file; tests replace it to make the write fail part way. */
internal fun atomicJsonDatasetWriter(writeFile: (Path, String) -> Unit = { path, text -> path.writeText(text) }) = object : DatasetWriter {
    override suspend fun write(task: SWETask, datasetPath: Path) = withContext(Dispatchers.IO) {
        val existingTasks = if (datasetPath.exists()) extractTasksFromFile<SWETask>(datasetPath) else emptyList()
        val dataset = (existingTasks.filter { it.instanceId != task.instanceId } + task).sorted()
        replaceFileAtomically(datasetPath, serializeTasksToString(dataset, SWETask.serializer()), writeFile)
    }
}

/**
 * Replaces [filePath] with [content] in one rename, so a write that fails part way leaves the previous file as it
 * was instead of truncated. [write] writes the content to the staging file.
 */
private fun replaceFileAtomically(filePath: Path, content: String, write: (Path, String) -> Unit) {
    val target = filePath.toAbsolutePath()
    target.createParentDirectories()
    // Next to the target, so the rename stays on one file system.
    val staging = Files.createTempFile(target.parent, ".${target.fileName}.", ".tmp")
    try {
        write(staging, content)
        Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(staging)
    }
}

/**
 * Writes each task with [HarborTaskWriter] into a staging directory next to its target, then replaces the task's
 * directory with it, so a write that fails part way leaves the previous directory as it was.
 *
 * The replacement is not atomic: the previous directory is deleted before the staged one is renamed into place. A
 * crash in between leaves the task without a directory, and the next run may not write it again: a hard kill leaves
 * the task's queue item RUNNING, and nothing claims it again. Such a task needs manual recovery, by putting its item
 * back to PENDING or validating it again.
 */
object ReplacingHarborTaskWriter : DatasetWriter {

    override suspend fun write(task: SWETask, datasetPath: Path) {
        val baseDir = HarborTaskWriter.resolveBaseDir(datasetPath)
        val taskDir = baseDir.resolve(task.instanceId)
        val stagingDir = withContext(Dispatchers.IO) {
            baseDir.createDirectories()
            Files.createTempDirectory(baseDir, ".${task.instanceId}.tmp-")
        }
        try {
            HarborTaskWriter.write(task, stagingDir)
            withContext(Dispatchers.IO) {
                if (Files.exists(taskDir)) taskDir.toFile().deleteRecursively()
                // Without an atomic rename a reader could see a partial task, so an unsupported one fails the write.
                Files.move(stagingDir.resolve(task.instanceId), taskDir, StandardCopyOption.ATOMIC_MOVE)
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (Files.exists(stagingDir)) stagingDir.toFile().deleteRecursively()
            }
        }
    }
}

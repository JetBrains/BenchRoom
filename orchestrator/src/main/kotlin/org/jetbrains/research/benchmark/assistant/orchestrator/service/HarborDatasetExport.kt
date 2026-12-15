package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.harbor.HarborFile
import org.jetbrains.research.benchmark.assistant.common.harbor.HarborTaskRenderer
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.toDatasetTask
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.UnconvertibleTask
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Streams a collection's accepted tasks as a zip of Harbor task directories, the same files the
 * pipeline's Harbor writer puts on disk. Only accepted tasks: before validation a task has no
 * environment or test commands, and a rejected one has no solution that passes its tests.
 */
class HarborDatasetExport(
    pageSize: Int = PAGE_SIZE,
    readPage: suspend (after: String?, limit: Int) -> List<TaskInstance>,
) : PagedTaskExport(pageSize, readPage) {

    companion object {
        fun forCollection(runService: PipelineRunService, collectionId: String, scope: OwnerScope) =
            HarborDatasetExport { after, limit ->
                runService.getTaskInstancesByCollectionIdAfter(collectionId, scope, TaskStatus.SUCCESS, after, limit)
            }

        /** A name usable as a directory on any OS, so the archive unpacks into one folder named after the dataset. */
        fun rootDirectoryName(datasetName: String): String =
            datasetName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "harbor-dataset" }
    }

    /** The tasks [writeZipTo] leaves out, and why. */
    suspend fun unconvertibleTasks(): List<UnconvertibleTask> {
        val unconvertible = mutableListOf<UnconvertibleTask>()
        forEachTask { task ->
            filesOf(task).onFailure { unconvertible += UnconvertibleTask(task.instanceId, it.message ?: it.toString()) }
        }
        return unconvertible
    }

    /**
     * Writes `<rootDirectory>/<instance id>/…` to [out] for every task that can be a Harbor task.
     * The rest are left out rather than failing the archive: they are still accepted, and still in
     * the JSON download, so one of them should not cost the user all the others.
     *
     * On [Dispatchers.IO] for the same reason as [JsonDatasetExport.writeTo]: [out] may block.
     */
    suspend fun writeZipTo(out: OutputStream, rootDirectory: String) {
        withContext(Dispatchers.IO) {
            val zip = ZipOutputStream(out)
            forEachTask { task ->
                filesOf(task).onSuccess { writeTask(zip, "$rootDirectory/${task.instanceId}", it) }
            }
            zip.finish()
        }
    }

    // Only IllegalStateException: that is how the renderer says a task cannot be a Harbor task.
    // Anything else is a bug, and should not be reported to the user as a property of their task.
    private fun filesOf(task: TaskInstance): Result<List<HarborFile>> = try {
        Result.success(HarborTaskRenderer.render(task.toDatasetTask()))
    } catch (e: IllegalStateException) {
        Result.failure(e)
    }

    private fun writeTask(zip: ZipOutputStream, taskDirectory: String, files: List<HarborFile>) {
        for (file in files) {
            zip.putNextEntry(ZipEntry("$taskDirectory/${file.path}"))
            zip.write(file.content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
}

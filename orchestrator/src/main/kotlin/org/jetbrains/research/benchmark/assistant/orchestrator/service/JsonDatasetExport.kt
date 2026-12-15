package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.toDatasetTask
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.util.escapeNonAscii
import org.jetbrains.research.benchmark.assistant.common.util.prettyJson
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToString

/**
 * Streams a collection's dataset file a page at a time, byte-identical to [serializeTasksToString].
 * Holding it in one piece — in the browser or here — is the heap cost this exists to avoid.
 *
 * Exact rather than approximate because the rows arrive sorted by instance id, the order the file
 * wants, and kotlinx renders a pretty-printed list as its elements at one indent level.
 */
class JsonDatasetExport(
    pageSize: Int = PAGE_SIZE,
    readPage: suspend (after: String?, limit: Int) -> List<TaskInstance>,
) : PagedTaskExport(pageSize, readPage) {

    companion object {
        private const val INDENT = "  "

        fun forCollection(
            runService: PipelineRunService,
            collectionId: String,
            scope: OwnerScope,
            status: TaskStatus?,
        ) = JsonDatasetExport { after, limit ->
            runService.getTaskInstancesByCollectionIdAfter(collectionId, scope, status, after, limit)
        }
    }

    /**
     * Appends the file to [out]. Suspends on each page, so the response goes out as it is built.
     *
     * On [Dispatchers.IO] because [out] may block: Ktor's response writer does once the client
     * falls behind. Ktor already moves there itself, but this should not rely on its caller to.
     */
    suspend fun writeTo(out: Appendable) {
        withContext(Dispatchers.IO) {
            var wroteAny = false
            forEachTask { task ->
                out.append(if (wroteAny) ",\n" else "[\n")
                out.append(elementJson(task))
                wroteAny = true
            }
            // kotlinx writes an empty list as "[]", with no newline inside it.
            out.append(if (wroteAny) "\n]" else "[]")
        }
    }

    private fun elementJson(task: TaskInstance): String {
        // Built with the default Json, then pretty-printed — the order [serializeTasksToString] uses.
        val element = Json.encodeToJsonElement(SWETask.serializer(), task.toDatasetTask())
        return prettyJson.encodeToString(element)
            .lineSequence()
            .joinToString("\n$INDENT", prefix = INDENT)
            .escapeNonAscii()
    }
}

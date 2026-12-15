package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.toDatasetTask
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Every case compares against [serializeTasksToString] rather than a literal: what matters is that
 * streaming produces what the pipeline's writer would, and the format stays defined in one place.
 */
class JsonDatasetExportTest {

    @Test
    fun `streams the same bytes the pipeline writer produces`() = runTest {
        val tasks = listOf(minimal("a-1"), full("b-2"), minimal("c-3"))

        assertEquals(expected(tasks), export(tasks))
    }

    @Test
    fun `page boundaries leave no trace in the output`() = runTest {
        val tasks = (1..7).map { minimal("task-$it") }
        val whole = expected(tasks)

        // Every size from "a page per task" to "one page for the lot", including the sizes where the
        // last page comes out exactly full and the loop has to ask again to find the end.
        for (pageSize in 1..8) {
            assertEquals(whole, export(tasks, pageSize), "pageSize=$pageSize")
        }
    }

    @Test
    fun `an empty collection is an empty json array`() = runTest {
        assertEquals(expected(emptyList()), export(emptyList()))
        assertEquals("[]", export(emptyList()))
    }

    @Test
    fun `a single task still gets the array around it`() = runTest {
        val tasks = listOf(full("only-1"))

        assertEquals(expected(tasks), export(tasks))
    }

    // The format escapes non-ASCII, and the export applies that per page — which is only equivalent
    // to applying it to the whole file because the escape is per character.
    @Test
    fun `non-ascii survives being escaped a page at a time`() = runTest {
        val tasks = listOf(
            minimal("u-1").copy(problemStatement = "Ошибка в парсере — падает на «кавычках»"),
            minimal("u-2").copy(problemStatement = "絵文字 🙂 and a tab\tand a newline\nin the middle"),
        )

        for (pageSize in 1..3) {
            assertEquals(expected(tasks), export(tasks, pageSize), "pageSize=$pageSize")
        }
    }

    // The rows arrive sorted by the query; re-sorting here would be a second opinion on the order.
    @Test
    fun `writes the rows in the order it is given them`() = runTest {
        val tasks = listOf(minimal("z-1"), minimal("a-2"))

        assertEquals(expected(tasks), export(tasks))
    }

    // Under offset paging this wrote task-3 twice.
    @Test
    fun `a task joining the set mid-export does not duplicate another`() = runTest {
        val rows = (1..6).map { minimal("task-$it") }.toMutableList()
        val present = rows.toList()

        val file = exportChanging(rows, pageSize = 3) { rows += minimal("task-0") }

        assertEquals(expected(present), file)
    }

    // Under offset paging this dropped task-4.
    @Test
    fun `a task leaving the set mid-export does not drop another`() = runTest {
        val rows = (1..6).map { minimal("task-$it") }.toMutableList()
        val present = rows.toList()

        val file = exportChanging(rows, pageSize = 3) { rows.removeAll { it.instanceId == "task-2" } }

        assertEquals(expected(present), file)
    }

    private suspend fun export(tasks: List<TaskInstance>, pageSize: Int = PagedTaskExport.PAGE_SIZE): String {
        val out = StringBuilder()
        JsonDatasetExport(pageSize) { after, limit ->
            tasks.filter { after == null || it.instanceId > after }.take(limit)
        }.writeTo(out)
        return out.toString()
    }

    /** Applies [change] between the first and second page reads. */
    private suspend fun exportChanging(rows: List<TaskInstance>, pageSize: Int, change: () -> Unit): String {
        var reads = 0
        val out = StringBuilder()
        JsonDatasetExport(pageSize) { after, limit ->
            if (reads++ == 1) change()
            rows.sortedBy { it.instanceId }.filter { after == null || it.instanceId > after }.take(limit)
        }.writeTo(out)
        return out.toString()
    }

    private fun expected(tasks: List<TaskInstance>): String =
        serializeTasksToString(tasks.map { it.toDatasetTask() }, SWETask.serializer())

    /** Only the fields a row cannot be without, so the optional ones are exercised as absent. */
    private fun minimal(instanceId: String) = TaskInstance(
        instanceId = instanceId,
        changeId = instanceId.substringAfterLast("-"),
        repo = "test-owner/test-repo",
        baseCommit = "base-sha",
        patch = "diff --git a/Main.kt b/Main.kt",
        problemStatement = "Some problem",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        status = TaskStatus.PENDING,
    )

    private fun full(instanceId: String) = minimal(instanceId).copy(
        testPatch = "diff --git a/MainTest.kt b/MainTest.kt",
        hintsText = "a hint",
        tags = listOf("bug", "parser"),
        issueNumbers = listOf("12", "34"),
        failToPass = listOf(TestSuite("FailingTest", executionCommand = "./gradlew test --tests FailingTest")),
        passToPass = listOf(TestSuite("PassingTest", executionCommand = "./gradlew test --tests PassingTest")),
        dockerFileContent = "FROM openjdk:21",
        imageUrl = "registry.example.com/img:1",
        postCloneScript = "echo hello",
        postCloneScriptName = "setup.sh",
        url = "https://github.com/test-owner/test-repo/pull/1",
        isCommit = false,
        version = "1.2.3",
    )
}

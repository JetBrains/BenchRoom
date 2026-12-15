package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.harbor.HarborTaskRenderer
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.toDatasetTask
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.UnconvertibleTask
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Every case compares against [HarborTaskRenderer] rather than literal files: what matters is that
 * the archive holds what the pipeline's Harbor writer would put on disk, and the layout stays
 * defined in one place.
 */
class HarborDatasetExportTest {

    @Test
    fun `the archive holds each task's Harbor directory under the root directory`() = runTest {
        val tasks = listOf(accepted("a-1"), accepted("b-2").copy(imageUrl = null, hintsText = null))

        assertEquals(expectedEntries(tasks, root = "nightly"), zipEntries(export(tasks, root = "nightly")))
    }

    @Test
    fun `page boundaries leave no trace in the archive`() = runTest {
        val tasks = (1..5).map { accepted("task-$it") }
        val whole = expectedEntries(tasks, root = "ds")

        for (pageSize in 1..6) {
            assertEquals(whole, zipEntries(export(tasks, pageSize = pageSize)), "pageSize=$pageSize")
        }
    }

    @Test
    fun `an empty collection is a valid archive with no entries`() = runTest {
        assertEquals(emptyMap(), zipEntries(export(emptyList())))
    }

    @Test
    fun `tasks that convert leave nothing to report`() = runTest {
        assertEquals(emptyList(), exporter(listOf(accepted("a-1"), accepted("b-2"))).unconvertibleTasks())
    }

    @Test
    fun `reports every task that cannot be a Harbor task, with the reason`() = runTest {
        val tasks = listOf(
            accepted("a-1").copy(dockerFileContent = null),
            accepted("b-2"),
            accepted("c-3").copy(passToPass = listOf(TestSuite("NoCommandTest"))),
        )

        val unconvertible = exporter(tasks, pageSize = 1).unconvertibleTasks()

        assertEquals(listOf("a-1", "c-3"), unconvertible.map(UnconvertibleTask::instanceId))
        assertTrue(unconvertible[1].reason.contains("NoCommandTest"), unconvertible[1].reason)
    }

    @Test
    fun `tasks that cannot be Harbor tasks are left out of the archive, the rest are all in it`() = runTest {
        val convertible = listOf(accepted("b-2"), accepted("d-4"))
        val tasks = listOf(
            accepted("a-1").copy(dockerFileContent = null),
            convertible[0],
            accepted("c-3").copy(passToPass = listOf(TestSuite("NoCommandTest"))),
            convertible[1],
        )

        assertEquals(expectedEntries(convertible, root = "ds"), zipEntries(export(tasks, pageSize = 1)))
    }

    @Test
    fun `a dataset name becomes a single portable directory name`() {
        assertEquals("kotlin_nightly_2026", HarborDatasetExport.rootDirectoryName("kotlin/nightly 2026"))
        assertEquals("harbor-dataset", HarborDatasetExport.rootDirectoryName(".."))
    }

    private fun exporter(tasks: List<TaskInstance>, pageSize: Int = PagedTaskExport.PAGE_SIZE) =
        HarborDatasetExport(pageSize) { after, limit ->
            tasks.filter { after == null || it.instanceId > after }.take(limit)
        }

    private suspend fun export(
        tasks: List<TaskInstance>,
        root: String = "ds",
        pageSize: Int = PagedTaskExport.PAGE_SIZE,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        exporter(tasks, pageSize).writeZipTo(out, rootDirectory = root)
        return out.toByteArray()
    }

    private fun expectedEntries(tasks: List<TaskInstance>, root: String): Map<String, String> =
        tasks.flatMap { task ->
            HarborTaskRenderer.render(task.toDatasetTask()).map { "$root/${task.instanceId}/${it.path}" to it.content }
        }.toMap()

    private fun zipEntries(zip: ByteArray): Map<String, String> {
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                entries[entry.name] = input.readBytes().toString(Charsets.UTF_8)
            }
        }
        return entries
    }

    private fun accepted(instanceId: String) = TaskInstance(
        instanceId = instanceId,
        changeId = instanceId.substringAfterLast("-"),
        repo = "test-owner/test-repo",
        baseCommit = "base-sha",
        patch = "diff --git a/src/Main.kt b/src/Main.kt\n+fix",
        testPatch = "diff --git a/src/MainTest.kt b/src/MainTest.kt\n+test",
        problemStatement = "Some problem",
        hintsText = "a hint",
        tags = listOf("bug"),
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        failToPass = listOf(TestSuite("FailingTest", executionCommand = "./gradlew test --tests FailingTest")),
        passToPass = listOf(TestSuite("PassingTest", executionCommand = "./gradlew test --tests PassingTest")),
        dockerFileContent = "FROM openjdk:21",
        imageUrl = "registry.example.com/img:1",
        status = TaskStatus.SUCCESS,
    )
}

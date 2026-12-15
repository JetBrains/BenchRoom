package org.jetbrains.research.benchmark.assistant.dataset

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DatasetType
import org.jetbrains.research.benchmark.assistant.taskWriterFor
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromFile
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class DatasetWritersTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `the pipeline writes datasets with these writers`() {
        assertSame(AtomicJsonDatasetWriter, taskWriterFor(DatasetType.JSON))
        assertSame(ReplacingHarborTaskWriter, taskWriterFor(DatasetType.HARBOR))
    }

    @Test
    fun `the pipeline's JSON writer replaces the dataset file instead of writing into it`() = runTest {
        val dataset = tempDir.resolve("dataset.json")
        val writer = taskWriterFor(DatasetType.JSON)
        writer.write(task("1"), dataset)
        val written = assertNotNull(fileKey(dataset))

        writer.write(task("2"), dataset)

        // A write into the existing file keeps its file key, and that write is what a failure can leave truncated.
        assertNotEquals(written, fileKey(dataset))
    }

    @Test
    fun `a JSON replacement that fails part way keeps every saved task`() = runTest {
        val dataset = tempDir.resolve("dataset.json")
        val writer = taskWriterFor(DatasetType.JSON)
        writer.write(task("1"), dataset)
        writer.write(task("2"), dataset)
        val before = dataset.readText()
        val diskFillsUp = atomicJsonDatasetWriter { path, text ->
            path.writeText(text.take(5))
            throw IOException("Disk full")
        }

        assertFailsWith<IOException> { diskFillsUp.write(task("3"), dataset) }

        assertEquals(before, dataset.readText())
        assertEquals(listOf("dataset.json"), tempDir.toFile().list()!!.toList(), "The staging file was left behind")
        writer.write(task("3"), dataset)
        writer.write(task("3"), dataset)
        assertEquals(listOf("1", "2", "3").map { task(it).instanceId }, extractTasksFromFile<SWETask>(dataset).map { it.instanceId })
    }

    @Test
    fun `a Harbor write that fails part way leaves neither the task directory nor a staging directory`() = runTest {
        // A test suite without a command fails the write after the task directory is created.
        val task = harborTask(failToPass = listOf(TestSuite("FooTest", executionCommand = null)))

        assertFails { ReplacingHarborTaskWriter.write(task, tempDir) }

        assertEquals(emptyList(), tempDir.toFile().list()!!.toList())
    }

    @Test
    fun `a revalidated Harbor task replaces its directory, leaving nothing of the old version`() = runTest {
        val first = harborTask(dockerFileContent = "FROM ubuntu:22.04", hintsText = "Hint")
        ReplacingHarborTaskWriter.write(first, tempDir)
        val revalidated = harborTask(dockerFileContent = "FROM ubuntu:24.04", hintsText = null)

        ReplacingHarborTaskWriter.write(revalidated, tempDir)

        val taskDir = tempDir.resolve(first.instanceId)
        assertEquals("FROM ubuntu:24.04", taskDir.resolve("environment/debug/Dockerfile").readText())
        assertFalse(taskDir.resolve("hints.md").exists(), "A file only the old version had was kept")
        assertEquals(listOf(first.instanceId), tempDir.toFile().list()!!.toList())
    }

    @Test
    fun `a Harbor write that fails part way keeps the previous directory`() = runTest {
        ReplacingHarborTaskWriter.write(harborTask(dockerFileContent = "FROM ubuntu:22.04"), tempDir)
        val broken = harborTask(failToPass = listOf(TestSuite("FooTest", executionCommand = null)), dockerFileContent = "FROM ubuntu:24.04")

        assertFails { ReplacingHarborTaskWriter.write(broken, tempDir) }

        val taskDir = tempDir.resolve(broken.instanceId)
        assertEquals("FROM ubuntu:22.04", taskDir.resolve("environment/debug/Dockerfile").readText())
        assertEquals(listOf(broken.instanceId), tempDir.toFile().list()!!.toList(), "The staging directory was left behind")
    }

    private fun fileKey(path: Path) = Files.readAttributes(path, BasicFileAttributes::class.java).fileKey()

    private fun task(changeId: String) = TestDataFactory.dummySWETask(changeId = changeId)

    private fun harborTask(
        failToPass: List<TestSuite> = listOf(TestSuite("FooTest", executionCommand = "mvn test -Dtest=FooTest")),
        dockerFileContent: String = "FROM ubuntu:22.04",
        hintsText: String? = "Hint",
    ) = TestDataFactory.dummySWETask(
        changeId = "14",
        repository = SWETask.Repository(
            owner = "owner",
            name = "repo",
            commit = "deadbeef",
            version = "1",
            environment = Environment(dockerFileContent = dockerFileContent, imageUrl = "registry.example.com/foo:1"),
        ),
        codeChange = TestDataFactory.dummyCodeChange(changeId = "14", codePatch = CODE_PATCH, testPatch = TEST_PATCH),
        problemContext = SWETask.ProblemContext("Problem", hintsText, setOf("bug")),
        tests = SWETask.Tests(failToPass = failToPass, passToPass = emptyList()),
    )
}

private val CODE_PATCH = """
    diff --git a/src/main/java/Foo.java b/src/main/java/Foo.java
    index 1234567..abcdef0 100644
    --- a/src/main/java/Foo.java
    +++ b/src/main/java/Foo.java
    @@ -1,1 +1,2 @@
    +// fix
     line
""".trimIndent()

private val TEST_PATCH = """
    diff --git a/src/test/java/FooTest.java b/src/test/java/FooTest.java
    index 1234567..abcdef0 100644
    --- a/src/test/java/FooTest.java
    +++ b/src/test/java/FooTest.java
    @@ -1,1 +1,2 @@
    +// new test
     line
""".trimIndent()

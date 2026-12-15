package org.jetbrains.research.benchmark.assistant.tasks.harbor

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

private val RENAME_TEST_PATCH = """
    diff --git a/src/test/java/OldTest.java b/src/test/java/NewTest.java
    similarity index 100%
    rename from src/test/java/OldTest.java
    rename to src/test/java/NewTest.java
""".trimIndent()

class HarborTaskWriterTest {

    private fun buildValidBuilder(
        hintsText: String? = "Hint",
        tags: Set<String>? = setOf("bug"),
        failToPass: List<TestSuite> = listOf(TestSuite("FooTest", executionCommand = "mvn test -Dtest=FooTest")),
        passToPass: List<TestSuite> = listOf(TestSuite("BarTest", executionCommand = "mvn test -Dtest=BarTest")),
        testPatch: String = TEST_PATCH,
        imageUrl: String? = "registry.example.com/foo:1",
        dockerFileContent: String = "FROM ubuntu:22.04",
    ): SWETaskBuilder = TestDataFactory.dummyTaskBuilder(
        repository = TestDataFactory.dummyRepositoryBuilder(
            environment = Environment(
                dockerFileContent = dockerFileContent,
                imageUrl = imageUrl,
            )
        ),
        pullRequest = TestDataFactory.dummyCodeChangeBuilder(
            changeId = "14",
            codePatch = CODE_PATCH,
            testPatch = testPatch,
        ),
        problemContext = SWETask.ProblemContext("Problem", hintsText, tags),
        tests = SWETask.Tests(failToPass = failToPass, passToPass = passToPass),
    )

    private fun fixture(path: String): String =
        javaClass.getResourceAsStream("/harbor-task-fixtures/$path")
            ?.bufferedReader()
            ?.readText()
            ?: error("Fixture not found: /harbor-task-fixtures/$path")

    @Test
    fun `written files match fixtures`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder().build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        for (path in listOf(
            "instruction.md",
            "hints.md",
            "task.toml",
            "environment/Dockerfile",
            "environment/docker-compose.yaml",
            "environment/debug/Dockerfile",
            "tests/test.sh",
            "tests/test_patch.diff",
            "solution/solve.sh",
            "solution/code_patch.diff",
        )) {
            assertEquals(fixture(path), taskDir.resolve(path).toFile().readText(), path)
        }
    }

    @Test
    fun `hints md is not written when hintsText is null`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(hintsText = null).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertFalse(taskDir.resolve("hints.md").toFile().exists())
    }

    @Test
    fun `tags with quotes are escaped in task toml`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(tags = setOf("""has "quote"""")).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertEquals(fixture("task-quoted-tags.toml"), taskDir.resolve("task.toml").toFile().readText())
    }

    @Test
    fun `command with quotes is escaped in test sh`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(failToPass = listOf(TestSuite("T", executionCommand = """echo "hello""""))).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertEquals(fixture("tests/test-quoted-cmd.sh"), taskDir.resolve("tests/test.sh").toFile().readText())
    }

    @Test
    fun `renamed test file includes both old and new paths in test sh`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(testPatch = RENAME_TEST_PATCH).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertEquals(fixture("tests/test-rename-patch.sh"), taskDir.resolve("tests/test.sh").toFile().readText())
    }

    @Test
    fun `when imageUrl is null environment Dockerfile contains the full dockerfile content`(@TempDir tempDir: Path) = runTest {
        val dockerfileContent = "FROM custom:latest\nRUN echo hi"
        val task = buildValidBuilder(imageUrl = null, dockerFileContent = dockerfileContent).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertEquals(dockerfileContent, taskDir.resolve("environment/Dockerfile").toFile().readText())
    }

    @Test
    fun `docker-compose yaml is written when imageUrl is null`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(imageUrl = null).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertEquals(fixture("environment/docker-compose.yaml"), taskDir.resolve("environment/docker-compose.yaml").toFile().readText())
    }

    @Test
    fun `when imageUrl is null environment debug subdirectory is not created`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(imageUrl = null).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        assertFalse(taskDir.resolve("environment/debug").toFile().exists())
    }

    @Test
    fun `when imageUrl is null task toml omits docker_image line`(@TempDir tempDir: Path) = runTest {
        val task = buildValidBuilder(imageUrl = null).build()
        HarborTaskWriter.write(task, tempDir)
        val taskDir = tempDir.resolve(task.instanceId)
        val toml = taskDir.resolve("task.toml").toFile().readText()
        assertFalse(toml.contains("docker_image"))
    }

    @Test
    fun `write uses parent directory when outputPath is an existing file`(@TempDir tempDir: Path) = runTest {
        val existingFile = tempDir.resolve("dataset.json")
        existingFile.toFile().writeText("[]")
        val task = buildValidBuilder().build()
        HarborTaskWriter.write(task, existingFile)
        val taskDir = tempDir.resolve(task.instanceId)
        assertEquals(tempDir, taskDir.parent)
        assertTrue(taskDir.resolve("instruction.md").toFile().exists())
    }

    @Test
    fun `write creates outputPath directory if it does not exist`(@TempDir tempDir: Path) = runTest {
        val nonExistentDir = tempDir.resolve("new-harbor-tasks")
        val task = buildValidBuilder().build()
        HarborTaskWriter.write(task, nonExistentDir)
        val taskDir = nonExistentDir.resolve(task.instanceId)
        assertTrue(nonExistentDir.toFile().isDirectory)
        assertTrue(taskDir.resolve("instruction.md").toFile().exists())
    }
}

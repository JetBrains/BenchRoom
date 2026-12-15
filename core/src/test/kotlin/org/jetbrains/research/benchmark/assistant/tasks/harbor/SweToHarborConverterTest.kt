package org.jetbrains.research.benchmark.assistant.tasks.harbor

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val MINIMAL_CODE_PATCH = """
    diff --git a/Foo.java b/Foo.java
    index 1234567..abcdef0 100644
    --- a/Foo.java
    +++ b/Foo.java
    @@ -1,1 +1,1 @@
    -old
    +new
""".trimIndent()

private val MINIMAL_TEST_PATCH = """
    diff --git a/FooTest.java b/FooTest.java
    index 1234567..abcdef0 100644
    --- a/FooTest.java
    +++ b/FooTest.java
    @@ -1,1 +1,2 @@
    +// new test
     line
""".trimIndent()

class SweToHarborConverterTest {

    private fun converter(fallbackFormat: String? = "registry.example.com/{instance_id}:latest") =
        SweToHarborConverter(fallbackFormat)

    private fun buildTaskJson(
        instanceId: String = "owner_repo-1",
        repo: String = "owner/repo",
        baseCommit: String = "abc123",
        version: String = "1.0",
        setupScriptsDockerFile: String? = "FROM ubuntu:22.04",
        environmentDockerFile: String? = null,
        environmentImageUrl: String? = null,
    ) = buildJsonObject {
        put("instance_id", instanceId)
        put("repo", repo)
        put("base_commit", baseCommit)
        put("version", version)
        put("patch", MINIMAL_CODE_PATCH)
        put("test_patch", MINIMAL_TEST_PATCH)
        put("problem_statement", "Fix the bug")
        put("created_at", "2024-01-01 00:00:00+00:00")
        put("FAIL_TO_PASS", "[\"TestFoo\"]")
        put("PASS_TO_PASS", "[]")
        put("is_commit", false)
        put("url", "https://git.example.com/owner/repo")
        putJsonArray("fail_to_pass_test_execution_commands") {
            add(JsonPrimitive("./gradlew test --tests TestFoo"))
        }
        setupScriptsDockerFile?.let {
            putJsonObject("setup_scripts") { put("dockerFileContent", it) }
        }
        environmentDockerFile?.let {
            putJsonObject("environment") {
                put("dockerFileContent", it)
                environmentImageUrl?.let { url -> put("imageUrl", url) }
            }
        }
    }

    private fun singleTaskJson(task: kotlinx.serialization.json.JsonObject = buildTaskJson()) =
        buildJsonArray { add(task) }.toString()

    @Test
    fun `setup_scripts is converted to environment`(@TempDir tempDir: Path) = runTest {
        val json = singleTaskJson(buildTaskJson(setupScriptsDockerFile = "FROM ubuntu:22.04"))
        converter().convert(json, tempDir)
        val taskDir = tempDir.resolve("owner_repo-1")
        assertEquals("FROM ubuntu:22.04", taskDir.resolve("environment/debug/Dockerfile").readText())
    }

    @Test
    fun `task is skipped when neither environment nor setup_scripts present`(@TempDir tempDir: Path) = runTest {
        val json = singleTaskJson(buildTaskJson(setupScriptsDockerFile = null))
        converter().convert(json, tempDir)
        assertFalse(tempDir.resolve("owner_repo-1").toFile().exists())
    }

    @Test
    fun `fallback format is applied when task has no imageUrl`(@TempDir tempDir: Path) = runTest {
        val json = singleTaskJson(buildTaskJson(setupScriptsDockerFile = null, environmentDockerFile = "FROM ubuntu"))
        converter(fallbackFormat = "registry.example.com/{instance_id}:latest").convert(json, tempDir)
        val dockerfile = tempDir.resolve("owner_repo-1/environment/Dockerfile").readText()
        assertEquals("FROM registry.example.com/owner_repo-1:latest\n", dockerfile)
    }

    @Test
    fun `task own imageUrl is preserved over fallback format`(@TempDir tempDir: Path) = runTest {
        val json = singleTaskJson(buildTaskJson(
            setupScriptsDockerFile = null,
            environmentDockerFile = "FROM ubuntu",
            environmentImageUrl = "existing.com/image:v1",
        ))
        converter(fallbackFormat = "registry.fallback.com/{instance_id}:latest").convert(json, tempDir)
        val dockerfile = tempDir.resolve("owner_repo-1/environment/Dockerfile").readText()
        assertEquals("FROM existing.com/image:v1\n", dockerfile)
    }

    @Test
    fun `task is written without imageUrl when no format given`(@TempDir tempDir: Path) = runTest {
        val json = singleTaskJson(buildTaskJson(setupScriptsDockerFile = null, environmentDockerFile = "FROM ubuntu"))
        converter(fallbackFormat = null).convert(json, tempDir)
        val toml = tempDir.resolve("owner_repo-1/task.toml").readText()
        assertFalse(toml.contains("docker_image"))
    }

    @Test
    fun `all four template placeholders are substituted and lowercased`(@TempDir tempDir: Path) = runTest {
        val json = singleTaskJson(buildTaskJson(
            instanceId = "myOwner_myRepo-42",
            repo = "myOwner/myRepo",
            baseCommit = "Deadbeef",
            version = "2.0",
            setupScriptsDockerFile = null,
            environmentDockerFile = "FROM ubuntu",
        ))
        val format = "reg.io/{instance_id}/{base_commit}/{version}:stable"
        converter(fallbackFormat = format).convert(json, tempDir)
        val dockerfile = tempDir.resolve("myOwner_myRepo-42/environment/Dockerfile").readText()
        assertEquals("FROM reg.io/myowner_myrepo-42/deadbeef/2.0:stable\n", dockerfile)
    }
}

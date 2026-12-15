package org.jetbrains.research.benchmark.assistant.docker.registry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DockerCredentialHelperTest {
    @TempDir
    lateinit var directory: Path

    private val registry = "example.invalid"
    private val reply = """{"Username":"_dcgcloud_token","Secret":"test-access-token"}"""

    @Test
    fun `registry helper overrides the default credential store`() = runTest {
        config("""{"credHelpers":{"$registry":"gcloud"},"credsStore":"desktop"}""")
        val credentials = dockerHelperCredentials(registry, directory) { helper, server ->
            assertEquals("gcloud", helper)
            assertEquals(registry, server)
            TerminalCommandRunner.CommandResult(0, reply)
        }
        assertEquals("_dcgcloud_token", credentials.username)
        assertEquals("test-access-token", credentials.password)
    }

    @Test
    fun `default credential store is used when registry has no helper`() = runTest {
        config("""{"credHelpers":{"other.registry":"other"},"credsStore":"desktop"}""")
        dockerHelperCredentials(registry, directory) { helper, _ ->
            assertEquals("desktop", helper)
            TerminalCommandRunner.CommandResult(0, reply)
        }
    }

    @Test
    fun `helper receives get and registry on stdin through the process runner`() = runTest {
        config("""{"credHelpers":{"$registry":"fixture"}}""")
        val script = directory.resolve("docker-credential-fixture")
        script.writeText("""
            #!/bin/sh
            [ "${'$'}1" = get ] || exit 1
            read -r registry
            [ "${'$'}registry" = "$registry" ] || exit 2
            printf '%s\n' '$reply'
        """.trimIndent())
        assertTrue(script.toFile().setExecutable(true))
        val credentials = dockerHelperCredentials(registry, directory) { helper, server ->
            TerminalCommandRunner.runCommand(directory.resolve("docker-credential-$helper").toString(), "get", input = "$server\n")
        }
        assertEquals("test-access-token", credentials.password)
    }

    @Test
    fun `missing Docker config gives setup guidance`() = runTest {
        val error = assertFailsWith<IllegalArgumentException> { dockerHelperCredentials(registry, directory) }
        assertTrue(error.message!!.contains("gcloud auth configure-docker $registry"))
    }

    @Test
    fun `unconfigured helper gives setup guidance without running a helper`() = runTest {
        config("""{"auths":{}}""")
        val error = assertFailsWith<IllegalArgumentException> {
            dockerHelperCredentials(registry, directory) { _, _ -> error("Must not run") }
        }
        assertTrue(error.message!!.contains("gcloud auth configure-docker $registry"))
    }

    @Test
    fun `failed registry helper does not fall back or disclose its output`() = runTest {
        config("""{"credHelpers":{"$registry":"gcloud"},"credsStore":"desktop"}""")
        val error = assertFailsWith<IllegalStateException> {
            dockerHelperCredentials(registry, directory) { helper, _ ->
                assertEquals("gcloud", helper)
                TerminalCommandRunner.CommandResult(1, "sensitive-stdout", "sensitive-stderr")
            }
        }
        assertTrue(error.message!!.contains("exit 1"))
        assertFalse(error.stackTraceToString().contains("sensitive-"))
    }

    @Test
    fun `malformed or incomplete helper replies do not disclose secrets`() = runTest {
        config("""{"credHelpers":{"$registry":"gcloud"}}""")
        for (output in listOf("sensitive-output", """{"Secret":"sensitive-token"}""", """{"Username":"user","Secret":""}""")) {
            val error = assertFailsWith<IllegalStateException> {
                dockerHelperCredentials(registry, directory) { _, _ -> TerminalCommandRunner.CommandResult(0, output) }
            }
            assertFalse(error.stackTraceToString().contains("sensitive-"))
        }
    }

    @Test
    fun `malformed Docker config does not disclose its contents`() = runTest {
        config("""{"auths":{"sensitive-config"""")
        val error = assertFailsWith<IllegalArgumentException> { dockerHelperCredentials(registry, directory) }
        assertFalse(error.stackTraceToString().contains("sensitive-config"))
    }

    @Test
    fun `missing executable gives a sanitized actionable error`() = runTest {
        config("""{"credHelpers":{"$registry":"gcloud"}}""")
        val error = assertFailsWith<IllegalStateException> {
            dockerHelperCredentials(registry, directory) { _, _ -> throw java.io.IOException("sensitive-error") }
        }
        assertTrue(error.message!!.contains("PATH"))
        assertFalse(error.stackTraceToString().contains("sensitive-error"))
    }

    @Test
    fun `cancellation of helper resolution is preserved`() = runTest {
        config("""{"credHelpers":{"$registry":"gcloud"}}""")
        assertFailsWith<CancellationException> {
            dockerHelperCredentials(registry, directory) { _, _ -> throw CancellationException("cancelled") }
        }
    }

    private fun config(json: String) = directory.resolve("config.json").writeText(json)
}

package org.jetbrains.research.benchmark.assistant.docker.content.bake

import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.runCommand
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The removal script in a real container. A path that cannot be removed is a file in a read-only directory, removed
 * as a user other than root; root in the bake's container can remove anything that is not a mount point.
 */
@Tag("docker")
class RemovePathsScriptTest {

    @Test
    fun `a path that survives fails a required removal`() = runBlocking {
        val result = removeAs(required = true)

        assertEquals(1, result.exitCode, result.output)
        assertTrue("could not remove /locked/secret" in result.output && "removed /free/secret" in result.output, result.output)
    }

    @Test
    fun `a path that survives is only reported when removal is not required`() = runBlocking {
        val result = removeAs(required = false)

        assertEquals(0, result.exitCode, result.output)
        assertTrue("could not remove /locked/secret" in result.output && "removed /free/secret" in result.output, result.output)
    }

    private suspend fun removeAs(required: Boolean) = runCommand(
        "docker", "run", "--rm", "-i",
        "-e", "PATHS_TO_REMOVE=/locked/secret\n/free/secret\n/missing",
        "-e", "REQUIRE_REMOVAL=$required",
        "debian:bookworm-slim",
        "bash", "-c",
        "mkdir -p /locked /free && touch /locked/secret /free/secret && chmod 555 /locked && useradd u && chown u /free && " +
            "runuser -u u -- bash",
        redirectErrorStream = true,
        input = CommonScripts.removePaths.text,
    )
}

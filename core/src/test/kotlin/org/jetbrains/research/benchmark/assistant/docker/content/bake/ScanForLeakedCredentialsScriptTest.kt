package org.jetbrains.research.benchmark.assistant.docker.content.bake

import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.runCommand
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The leak scan script in a real container, run as a user other than root, who can be kept from a file or from the
 * temporary directory. An incomplete scan must not pass as a clean one.
 */
@Tag("docker")
class ScanForLeakedCredentialsScriptTest {

    @Test
    fun `a clean tree passes, and its config json files are handed to the caller`() = runBlocking {
        val result = scan(setup = "echo '{}' > /home/u/work/config.json")

        assertEquals(0, result.exitCode, result.output)
        assertTrue("docker-config-candidate:/home/u/work/config.json" in result.output, result.output)
    }

    @Test
    fun `a file it cannot read fails the scan`() = runBlocking {
        val result = scan(setup = "echo unrelated > /home/u/app.properties && chmod 000 /home/u/app.properties")

        assertEquals(2, result.exitCode, result.output)
        assertTrue("could not read /home/u/app.properties" in result.output, result.output)
    }

    @Test
    fun `a temporary file it cannot create fails the scan`() = runBlocking {
        val result = scan(setup = "true", tmpDir = "/nonexistent")

        assertEquals(2, result.exitCode, result.output)
        assertTrue("could not create the candidate list" in result.output, result.output)
    }

    private suspend fun scan(setup: String, tmpDir: String = "/tmp") = runCommand(
        "docker", "run", "--rm", "-i",
        "-e", "HOME_DIR=/home/u", "-e", "WORK_DIR=/home/u/work", "-e", "TMPDIR=$tmpDir",
        "-e", "SCAN_VARIABLES=SAMPLE_TOKEN", "-e", "SAMPLE_TOKEN=bake-test-sample-token", "-e", "SETUP=$setup",
        "debian:bookworm-slim",
        "bash", "-c",
        "useradd -m u && mkdir /home/u/work && chown u /home/u/work && runuser -u u -- bash -c \"${'$'}SETUP\" && runuser -u u -- bash",
        redirectErrorStream = true,
        input = bakeResource("common/scan-for-leaked-credentials.sh"),
    )
}

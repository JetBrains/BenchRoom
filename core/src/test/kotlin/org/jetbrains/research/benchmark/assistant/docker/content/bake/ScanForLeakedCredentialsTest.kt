package org.jetbrains.research.benchmark.assistant.docker.content.bake

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.CommandResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * How the bake reads the scan script's result, and which `config.json` files it rejects for Docker registry
 * credentials. Root in the bake's container can read every file, so `ImageBakerTest` cannot produce an incomplete scan;
 * `ScanForLeakedCredentialsScriptTest` checks that the script reports one.
 */
class ScanForLeakedCredentialsTest {

    private val containerService = mockk<DockerContainerService>()
    private val bake = BakeSteps(mockk(), containerService, home = "/root", workDir = "/root/agent-work")

    @Test
    fun `an incomplete scan fails the bake`() = runBlocking {
        scanScriptReturns(CommandResult(2, "could not read /root/app.properties"))

        assertEquals("The credential leak scan could not complete (exit code 2), so container C is not committed", scan())
    }

    @Test
    fun `a Docker config that cannot be read fails the bake`() = runBlocking {
        candidateConfigReads(CommandResult(1, ""))

        assertEquals("Could not read $CONFIG to check it for Docker registry credentials", scan())
    }

    @Test
    fun `an auths entry with an auth fails the bake`() = runBlocking {
        assertRejected("""{"auths":{"registry.example":{"auth":"dXNlcjp0b2tlbg=="}}}""")
    }

    @Test
    fun `an auth on its own line, which a line-based search misses, fails the bake`() = runBlocking {
        assertRejected("{\"auths\":{\"registry.example\":{\"auth\":\n\"dXNlcjp0b2tlbg==\"}}}")
    }

    @Test
    fun `an identity token fails the bake`() = runBlocking {
        assertRejected("""{"auths": {"registry.example": {"identitytoken": "token-value"}}}""")
    }

    @Test
    fun `the config docker logout leaves passes`() = runBlocking {
        assertAccepted("""{"auths": {}}""")
    }

    @Test
    fun `an entry that only names a credential helper passes`() = runBlocking {
        assertAccepted("""{"auths": {"registry.example": {}}, "credsStore": "desktop"}""")
    }

    @Test
    fun `an application config with an auth setting passes`() = runBlocking {
        assertAccepted("""{"auth": "basic", "port": 8080}""")
    }

    @Test
    fun `a config json that is not JSON passes, as the raw-value scan covers it`() = runBlocking {
        assertAccepted("auth = \"dXNlcjp0b2tlbg==\"")
    }

    private suspend fun assertRejected(config: String) {
        candidateConfigReads(CommandResult(0, config))
        assertEquals("Docker registry credentials are still in $CONFIG in container C, so it is not committed", scan())
    }

    private suspend fun assertAccepted(config: String) {
        candidateConfigReads(CommandResult(0, config))
        assertNull(scan())
    }

    private suspend fun scan() = bakeFailureOf { scanForLeakedCredentials(bake, mapOf("SAMPLE_TOKEN" to "bake-test-sample-token")) }

    private fun candidateConfigReads(result: CommandResult) {
        scanScriptReturns(CommandResult(0, "scanning 1 candidate file(s)\ndocker-config-candidate:$CONFIG\n"))
        coEvery { containerService.runScriptInContainer(any(), match { it.startsWith("cat") }, any(), any()) } returns result
    }

    private fun scanScriptReturns(result: CommandResult) {
        coEvery { containerService.runScriptInContainer(any(), bakeResource("common/scan-for-leaked-credentials.sh"), any(), any()) } returns result
    }

    private companion object {
        const val CONFIG = "/root/agent-work/.docker/config.json"
    }
}

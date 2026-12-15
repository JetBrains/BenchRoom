package org.jetbrains.research.benchmark.assistant.housekeeping

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerDataKind
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The cleanup of Docker's data runs a script on this machine: no Docker needed for these. */
class DockerDiskProbeTest {

    @TempDir
    lateinit var dir: Path

    private val pids = mutableListOf<Long>()

    @AfterEach
    fun killLeftovers() {
        (pids + recorded("forked")).forEach { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
    }

    private fun recorded(file: String): List<Long> =
        dir.resolve(file).takeIf { it.exists() }?.readText()?.lines()?.mapNotNull { it.trim().toLongOrNull() }.orEmpty()

    // Like docker-images.sh: a pipeline, so the shell has a child that has a child of its own
    private fun hangingScript(): Path = dir.resolve("hang.sh").also {
        it.writeText(
            """
            echo ${'$'}${'$'} > '$dir/shell'
            sh -c 'echo ${'$'}${'$'} > "$dir/child"; exec sleep 300' | while read -r _; do :; done
            """.trimIndent(),
        )
    }

    // A subshell starts up to 400 processes as fast as it can around the 2 s timeout: one started after the processes
    // are listed and before its parent is killed would be left to init, unless the tree is stopped first
    private fun forkingScript(): Path = dir.resolve("fork.sh").also {
        it.writeText(
            """
            echo ${'$'}${'$'} > '$dir/shell'
            (
              sleep 1.8; i=0
              while [ ${'$'}i -lt 400 ]; do sh -c 'echo ${'$'}${'$'} >> "$dir/forked"; exec sleep 300' & i=${'$'}((i + 1)); done
              wait
            ) | cat
            """.trimIndent(),
        )
    }

    private fun target(script: Path) =
        CacheTarget("images", CacheTarget.Source.Docker(DockerDataKind.IMAGES), limitKb = 1, cleanupScript = script)

    private suspend fun started(vararg files: String = arrayOf("shell", "child")): List<Long> {
        withTimeout(10.seconds) { while (files.any { !dir.resolve(it).exists() }) delay(50) }
        return files.flatMap { recorded(it) }.also { pids.addAll(it) }
    }

    private fun assertStopped(pids: List<Long>) = pids.forEach { pid ->
        assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false), "process $pid is still running")
    }

    @Test
    fun `a host cleanup that times out is killed with its child processes`() = runBlocking {
        val probe = DockerDiskProbe("unused", cleanTimeout = 2.seconds)

        assertFailsWith<IllegalStateException> { probe.clean(target(hangingScript()), level = 1, sizeKb = 2, limitKb = 1) }

        assertStopped(started())
    }

    @Test
    fun `a host cleanup that is cancelled is killed with its child processes`() = runBlocking {
        val probe = DockerDiskProbe("unused")
        val cleanup = async { probe.clean(target(hangingScript()), level = 1, sizeKb = 2, limitKb = 1) }
        val pids = started()

        cleanup.cancelAndJoin()

        assertStopped(pids)
    }

    @Test
    fun `a host cleanup that keeps starting processes is stopped before it is killed, so none is left`() = runBlocking {
        val probe = DockerDiskProbe("unused", cleanTimeout = 2.seconds)

        assertFailsWith<IllegalStateException> { probe.clean(target(forkingScript()), level = 1, sizeKb = 2, limitKb = 1) }

        val forked = recorded("forked")
        assertTrue(forked.size > 10, "the script started ${forked.size} processes")
        assertStopped(started("shell") + forked)
    }

    // The child is stopped in the first round, then its parent exits before it is stopped itself. Here it is killed
    // just before the second listing, the moment where such an exit leaves the child to init, out of the tree.
    @Test
    fun `a stopped process whose parent exits between two rounds is killed too`() = runBlocking {
        val script = dir.resolve("orphan.sh").also {
            it.writeText("""sh -c 'echo ${'$'}${'$'} > "$dir/parent"; sleep 300 & echo ${'$'}! > "$dir/child"; wait'""")
        }
        val shell = ProcessBuilder("sh", script.toString()).start().toHandle().also { pids += it.pid() }
        val (parent, child) = started("parent", "child")
        var listings = 0

        DockerDiskProbe.destroyTree(shell) {
            if (++listings == 2) {
                ProcessHandle.of(parent).ifPresent { it.destroyForcibly() }
                val deadline = System.nanoTime() + 10_000_000_000L
                while (ProcessHandle.of(child).flatMap { it.parent() }.map { it.pid() }.orElse(0) == parent && System.nanoTime() < deadline) Thread.sleep(20)
            }
            setOf(shell) + shell.descendants().toList()
        }

        assertTrue(listings >= 2)
        assertStopped(listOf(child))
    }

    @Test
    fun `the image size comes from docker system df, the build cache from the total of docker buildx du`() {
        assertEquals(3_376_000_000L / 1024, DockerDiskProbe.parseSystemDf("Images\t3.376GB\nContainers\t5.464MB\nLocal Volumes\t149.5GB\nBuild Cache\t157.3GB\n"))
        assertEquals(28_780L / 1024, DockerDiskProbe.parseBuildxDu("ID\tRECLAIMABLE\tSIZE\tLAST ACCESSED\nk01f*\ttrue\t4.096kB\tLess than a second ago\nReclaimable:\t28.78kB\nTotal:\t\t28.78kB\n"))
        assertEquals(0L, DockerDiskProbe.parseBuildxDu("Reclaimable:\t0B\nTotal:\t\t0B\n"))
        assertNull(DockerDiskProbe.parseBuildxDu("ERROR: no builder"))
    }
}

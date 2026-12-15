package org.jetbrains.research.benchmark.assistant.util

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.runCommand
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.test.assertTrue

/**
 * Real processes. A long one writes its PID before turning into a 10-minute `sleep`, so the test checks that exact
 * process. The test timeouts catch a wait that blocks until the process ends by itself instead of ending early.
 */
class TerminalCommandRunnerTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `keeps stdout and stderr apart unless asked to merge them`() = runBlocking {
        val script = "printf out; printf err >&2; exit 3"

        assertEquals(TerminalCommandRunner.CommandResult(3, "out", "err"), runCommand("sh", "-c", script))
        assertEquals(TerminalCommandRunner.CommandResult(3, "outerr"), runCommand("sh", "-c", script, redirectErrorStream = true))
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `feeds the input to the process's stdin, and ends stdin when there is none`() = runBlocking {
        assertEquals("piped script ran\n", runCommand("bash", input = "echo piped script ran\n").output)
        assertEquals("", runCommand("cat").output, "cat would wait forever on an open stdin")
    }

    @Test
    fun `adds the environment to the process's own`() = runBlocking {
        val result = runCommand("sh", "-c", "printf '%s %s' \"${'$'}BAKE_TEST_VALUE\" \"${'$'}{HOME:+home kept}\"", environment = mapOf("BAKE_TEST_VALUE" to "set"))

        assertEquals("set home kept", result.output)
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `kills a process that outlasts its caller's timeout`() = runBlocking {
        val pidFile = tempDir.resolve("pid")

        val result = withTimeoutOrNull(1.seconds) { runCommand(*longRunning(pidFile)) }

        assertNull(result)
        assertTrue(poll(5.seconds) { !alive(pidFile) }, "The timed-out process is still running")
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `kills the process when the caller is cancelled`() = runBlocking {
        val pidFile = tempDir.resolve("pid")
        val job = launch { runCommand(*longRunning(pidFile)) }
        assertTrue(poll(5.seconds) { alive(pidFile) }, "The process never started")

        job.cancelAndJoin()

        assertTrue(poll(5.seconds) { !alive(pidFile) }, "The process outlived its cancelled caller")
    }

    private fun longRunning(pidFile: Path) = arrayOf("sh", "-c", "echo $$ > '$pidFile'; exec sleep 600")

    private fun alive(pidFile: Path): Boolean {
        if (!pidFile.exists()) return false
        val pid = pidFile.readText().trim().toLongOrNull() ?: return false
        return ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
    }

    private suspend fun poll(limit: Duration, condition: () -> Boolean): Boolean {
        val step = 100.milliseconds
        repeat((limit / step).toInt()) {
            if (condition()) return true
            delay(step)
        }
        return condition()
    }
}

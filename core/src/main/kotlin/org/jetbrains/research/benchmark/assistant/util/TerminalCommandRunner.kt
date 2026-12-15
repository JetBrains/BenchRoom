package org.jetbrains.research.benchmark.assistant.util

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.nio.file.Path
import kotlin.concurrent.thread

object TerminalCommandRunner {

    private val logger = LoggerFactory.create(this::class)

    data class CommandResult(val exitCode: Int, val output: String, val stderr: String = "")

    /**
     * Waiting for the process suspends instead of blocking a thread, so a caller can bound it with
     * `withTimeout`: when the caller is cancelled, the process is killed.
     *
     * @param input written to the process's stdin, which is then closed
     * @param environment added to the process's environment, which keeps the values off its command line
     */
    suspend fun runCommand(
        vararg commands: String,
        workingDir: Path? = null,
        redirectErrorStream: Boolean = false,
        input: String? = null,
        environment: Map<String, String> = emptyMap(),
    ): CommandResult = withContext(Dispatchers.IO) {
        logger.debug { "Running command: ${commands.joinToString(" ")} in directory: ${workingDir ?: "current"}" }

        val process = ProcessBuilder(*commands)
            .redirectErrorStream(redirectErrorStream)
            .run { workingDir?.let { directory(it.toFile()) } ?: this }
            .apply { environment().putAll(environment) }
            .start()
        try {
            if (input == null) process.outputStream.close()
            else thread(isDaemon = true) { process.outputStream.bufferedWriter().use { it.write(input) } }
            val output = StringBuilder()
            val stderr = StringBuilder()
            val readers = listOfNotNull(
                readInBackground(process.inputStream, output),
                if (redirectErrorStream) null else readInBackground(process.errorStream, stderr),
            )
            val exitCode = process.onExit().await().exitValue()
            // A child that inherited the output can keep it open after the process exits.
            runInterruptible { readers.forEach { it.join() } }

            logger.debug { "Command completed with exit code: $exitCode" }

            CommandResult(exitCode, synchronized(output) { output.toString() }, synchronized(stderr) { stderr.toString() })
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun readInBackground(stream: InputStream, into: StringBuilder) = thread(isDaemon = true) {
        val text = stream.bufferedReader().readText()
        synchronized(into) { into.append(text) }
    }
}

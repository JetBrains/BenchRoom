package org.jetbrains.research.benchmark.assistant.housekeeping

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerDataKind
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Sizes in KiB of the targets that exist (a missing one is `null`), and the free space where Docker keeps its data. */
data class DiskMeasurement(val sizesKb: Map<String, Long?>, val freeKb: Long)

/** Both throw if Docker fails or does not answer in time; [CacheHousekeeping] logs that and goes on. */
interface DiskProbe {
    suspend fun measure(targets: List<CacheTarget>): DiskMeasurement

    /** Runs the target's cleanup script at [level]; true if it exited with 0. */
    suspend fun clean(target: CacheTarget, level: Int, sizeKb: Long, limitKb: Long): Boolean
}

/**
 * Measures and cleans through the `docker` CLI, so it works wherever BenchRoom reaches a Docker daemon (a Mac, a Linux
 * host, a TeamCity agent). Volumes and host paths are measured and cleaned in short-lived [helperImage] containers as
 * root, because Bazel leaves read-only directories of the container user behind. Free space is `df` inside such a
 * container: the file system that holds Docker's images and volumes.
 */
class DockerDiskProbe(
    private val helperImage: String,
    // `du` over a large cache volume takes minutes on Docker Desktop
    private val measureTimeout: Duration = 15.minutes,
    private val cleanTimeout: Duration = 30.minutes,
) : DiskProbe {

    override suspend fun measure(targets: List<CacheTarget>): DiskMeasurement = runInterruptible(Dispatchers.IO) {
        // Mounting a missing volume would create it, a missing bind source would be created as root: leave them out.
        val roots = targets.mapNotNull { target ->
            when (val source = target.source) {
                is CacheTarget.Source.Volume -> source.takeIf { volumeExists(it.name) }
                is CacheTarget.Source.HostPath -> source.takeIf { Files.exists(it.path) }
                is CacheTarget.Source.Docker -> null
            }
        }.distinct()
        val specs = targets.mapIndexedNotNull { i, target ->
            val root = roots.indexOf(target.source).takeIf { it >= 0 } ?: return@mapIndexedNotNull null
            "$i|$root|${target.subdir}|${target.exclude.joinToString(":")}"
        }
        val args = buildList {
            roots.forEachIndexed { i, root -> addAll(listOf("-v", "${mountSource(root)}:/m/$i:ro")) }
            addAll(listOf(helperImage, "sh", "-c", MEASURE_SCRIPT, "measure"))
            addAll(specs)
        }
        val result = runHelper(args, measureTimeout)
        check(result.exitCode == 0) { "Measuring the disk failed (exit ${result.exitCode}): ${result.output.takeLast(2000)}" }
        val lines = result.output.lines().map { it.trim().split(Regex("\\s+")) }
        val freeKb = lines.firstOrNull { it.size == 2 && it[0] == "free" }?.get(1)?.toLongOrNull()
            ?: error("No free space in the output: ${result.output.takeLast(2000)}")
        val sizes = lines.filter { it.size == 3 && it[0] == "size" }.associate { it[1].toInt() to it[2].toLong() }
        val dockerSizes = targets.mapNotNull { (it.source as? CacheTarget.Source.Docker)?.kind }.distinct()
            .associateWith { dockerDataKb(it) }
        val sizesKb = targets.withIndex().associate { (i, target) ->
            target.name to when (val source = target.source) {
                is CacheTarget.Source.Docker -> dockerSizes[source.kind]
                else -> sizes[i]
            }
        }
        DiskMeasurement(sizesKb, freeKb)
    }

    override suspend fun clean(target: CacheTarget, level: Int, sizeKb: Long, limitKb: Long): Boolean = runInterruptible(Dispatchers.IO) {
        val script = requireNotNull(target.cleanupScript) { "${target.name} has no cleanup" }
        // The contract with the cleanup scripts: docs/collection-pipeline-config.md, cache_housekeeping
        val env = mapOf("LEVEL" to "$level", "SIZE_KB" to "$sizeKb", "LIMIT_KB" to "$limitKb")
        val result = when (val source = target.source) {
            // Docker's data is cleaned with the docker CLI of the host
            is CacheTarget.Source.Docker -> run(listOf("sh", script.toAbsolutePath().toString()), cleanTimeout, env = env)
            else -> {
                val cacheTarget = "/cache" + if (target.subdir.isEmpty()) "" else "/${target.subdir}"
                val args = buildList {
                    addAll(listOf("-v", "${mountSource(source)}:/cache"))
                    (env + mapOf("TARGET" to cacheTarget, "EXCLUDE" to target.exclude.joinToString(" "))).forEach { (key, value) ->
                        addAll(listOf("-e", "$key=$value"))
                    }
                    // The content, not a bind mount of the file: the daemon may not see this file system (a remote daemon)
                    addAll(listOf(helperImage, "sh", "-c", script.readText(), "/cleanup.sh"))
                }
                runHelper(args, cleanTimeout)
            }
        }
        val output = result.output.trimEnd().takeLast(4000)
        logger.info { "Cleanup script ${script.fileName} of ${target.name} (level $level): exit ${result.exitCode}${if (output.isEmpty()) "" else "\n$output"}" }
        result.exitCode == 0
    }

    private fun mountSource(source: CacheTarget.Source): String = when (source) {
        is CacheTarget.Source.Volume -> source.name
        is CacheTarget.Source.HostPath -> source.path.toAbsolutePath().toString()
        is CacheTarget.Source.Docker -> error("Docker data is not mounted")
    }

    private fun volumeExists(name: String): Boolean = run(listOf("docker", "volume", "inspect", name), measureTimeout).exitCode == 0

    // The build cache is that of the current buildx builder, the one `docker buildx build` uses: `docker system df` only
    // knows the daemon's own builder, which is not the one in use after `docker buildx use` of a docker-container builder
    private fun dockerDataKb(kind: DockerDataKind): Long {
        val command = when (kind) {
            DockerDataKind.IMAGES -> listOf("docker", "system", "df", "--format", "{{.Type}}\t{{.Size}}")
            DockerDataKind.BUILD_CACHE -> listOf("docker", "buildx", "du")
        }
        val result = run(command, measureTimeout)
        check(result.exitCode == 0) { "${command.take(3).joinToString(" ")} failed: ${result.output.takeLast(2000)}" }
        val sizeKb = when (kind) {
            DockerDataKind.IMAGES -> parseSystemDf(result.output)
            DockerDataKind.BUILD_CACHE -> parseBuildxDu(result.output)
        }
        return sizeKb ?: error("No size in the output of ${command.take(3).joinToString(" ")}: ${result.output.takeLast(2000)}")
    }

    private data class Result(val exitCode: Int, val output: String)

    // Killing `docker run` leaves its container running: a named one can be removed.
    private fun runHelper(args: List<String>, timeout: Duration): Result {
        val name = "benchroom-housekeeping-${UUID.randomUUID().toString().take(8)}"
        return run(listOf("docker", "run", "--rm", "--name", name) + args, timeout) {
            run(listOf("docker", "rm", "-f", name), 1.minutes)
        }
    }

    // The output goes to a file: reading a pipe would block past the timeout.
    private fun run(args: List<String>, timeout: Duration, env: Map<String, String> = emptyMap(), onAbort: () -> Unit = {}): Result {
        val output = createTempFile("benchroom-housekeeping", ".log")
        val process = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(output.toFile())
            .also { it.environment().putAll(env) }
            .start()
        try {
            if (!process.waitFor(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
                error("${args.take(3).joinToString(" ")} did not finish within $timeout")
            }
            return Result(process.exitValue(), output.readText())
        } catch (e: Throwable) {
            // Timeout, or the coroutine was cancelled (runInterruptible interrupts waitFor)
            destroyTree(process.toHandle())
            onAbort()
            throw e
        } finally {
            output.deleteIfExists()
        }
    }

    companion object {
        private val logger = LoggerFactory.create(DockerDiskProbe::class)

        // Each round stops what the last one found; a tree that still grows after that many is killed as it is
        private const val MAX_STOP_ROUNDS = 100

        // Killing only `sh` leaves its children running (the subshell of a pipeline, a docker CLI call), and a child killed
        // before its own children leaves them to init, out of reach. So the tree is stopped first, round by round until
        // every descendant is stopped: a stopped process starts no new ones and nothing has died yet. Then all of it is
        // killed. Without `kill`, the processes listed at that moment are killed.
        internal fun destroyTree(root: ProcessHandle, snapshot: () -> Set<ProcessHandle> = { setOf(root) + root.descendants().toList() }) {
            // Also when cancelled: a pending interrupt would end the waits at once
            val interrupted = Thread.interrupted()
            val stopped = mutableSetOf<ProcessHandle>()
            var tree = snapshot()
            for (round in 1..MAX_STOP_ROUNDS) {
                val running = tree - stopped
                if (running.isEmpty() || !signal("STOP", running)) break
                stopped += running
                tree = snapshot()
            }
            // A stopped process whose parent exited before it was stopped itself went to init and left the tree: it would
            // stay stopped for good. A handle of a process that has exited kills nothing, also if its pid is reused
            val all = tree + stopped
            all.forEach { it.destroyForcibly() }
            all.forEach { handle -> runCatching { handle.onExit().get(1, TimeUnit.MINUTES) } }
            if (interrupted) Thread.currentThread().interrupt()
        }

        // False if `kill` cannot run; a process that has exited in the meantime makes it fail, but the others got the signal
        private fun signal(name: String, processes: Set<ProcessHandle>): Boolean = runCatching {
            ProcessBuilder(listOf("kill", "-$name") + processes.map { "${it.pid()}" })
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start().waitFor(10, TimeUnit.SECONDS)
        }.getOrDefault(false)

        // The arguments and the output: the comment at the top of the script
        private val MEASURE_SCRIPT = DockerDiskProbe::class.java.getResourceAsStream("/housekeeping/measure.sh")
            ?.bufferedReader()?.use { it.readText() }
            ?: error("housekeeping/measure.sh is not on the classpath")

        /** The images in `docker system df --format '{{.Type}}\t{{.Size}}'`: sizes like `3.376GB`, `534.1MB`, `0B` (powers of 1000). */
        internal fun parseSystemDf(output: String): Long? = output.lines()
            .map { it.split('\t') }
            .firstOrNull { it.size == 2 && it[0].trim() == "Images" }
            ?.let { parseSize(it[1].trim()) / 1024 }

        /** The `Total:` line at the end of `docker buildx du`, e.g. `Total:\t\t28.78kB`. */
        internal fun parseBuildxDu(output: String): Long? = output.lines()
            .map { it.trim() }
            .lastOrNull { it.startsWith("Total:") }
            ?.let { parseSize(it.removePrefix("Total:").trim()) / 1024 }

        private val SIZE = Regex("""([0-9.]+)\s*([kKMGT]?B)""")

        internal fun parseSize(text: String): Long {
            val (number, unit) = SIZE.matchEntire(text)?.destructured ?: error("Unknown size: $text")
            val factor = when (unit.uppercase()) {
                "B" -> 1.0
                "KB" -> 1e3
                "MB" -> 1e6
                "GB" -> 1e9
                "TB" -> 1e12
                else -> error("Unknown unit: $text")
            }
            return (number.toDouble() * factor).toLong()
        }
    }
}

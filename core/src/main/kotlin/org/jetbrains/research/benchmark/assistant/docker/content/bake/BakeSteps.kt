package org.jetbrains.research.benchmark.assistant.docker.content.bake

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val logger = LoggerFactory.createFileLogger()

/** A shell script in `resources/bake`, such as `gradle/resolve-gradle-home.sh`. */
internal class BakeScript(val path: String, val timeout: Duration) {
    val name = path.substringAfterLast('/').removeSuffix(".sh")
    val text: String = bakeResource(path)
}

internal fun bakeResource(path: String): String =
    checkNotNull(BakeScript::class.java.getResource("/bake/$path")) { "Missing bake resource $path" }.readText()

/**
 * One bake's access to its container: runs bake scripts with plain bash fed through stdin, with `$WORK_DIR` set and
 * each within its deadline, installs files, and logs what happens. A build tool's handler gets it for its hooks.
 */
internal class BakeSteps(
    val container: DockerContainer,
    private val containerService: DockerContainerService,
    val home: String,
    val workDir: String,
    private val installTimeout: Duration = 60.seconds,
) {
    private val resolved = mutableMapOf<String, String>()

    /** A value one hook finds and a later one needs, such as the output bases Bazel used, kept for this bake only. */
    private val values = mutableMapOf<BakeValue<*>, Any>()

    operator fun <T : Any> set(key: BakeValue<T>, value: T) {
        values[key] = value
    }

    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(key: BakeValue<T>): T? = values[key] as T?

    /**
     * @param user who runs the script, the image's user when `null`
     * @return the exit code, `-1` on a timeout, and the output
     */
    suspend fun run(script: BakeScript, env: Map<String, String> = emptyMap(), user: String? = null): Pair<Int, String> {
        val result = withContext(Dispatchers.IO) {
            withTimeoutOrNull(script.timeout) {
                containerService.runScriptInContainer(
                    container,
                    script.text,
                    shell = DockerContainerService.Shell.STDIN,
                    env = mapOf("WORK_DIR" to workDir) + env,
                    user = user,
                )
            }
        }
        val output = result?.output ?: "timed out after ${script.timeout}"
        output.trim().lines().filter { it.isNotBlank() }.forEach { logger.info { "  ${script.name}: $it" } }
        return (result?.exitCode ?: -1) to output
    }

    /** @throws BakeFailedException when [script] exits non-zero */
    suspend fun mustPass(script: BakeScript, env: Map<String, String> = emptyMap(), user: String? = null) {
        val (exitCode, output) = run(script, env, user)
        if (exitCode != 0) throw BakeFailedException("${script.name} failed (exit code $exitCode): ${output.trim()}")
    }

    /** The first line [script] prints, run once per bake. */
    suspend fun resolve(script: BakeScript): String = resolved[script.path] ?: run {
        val (exitCode, output) = run(script)
        val value = output.trim().lines().firstOrNull()?.trim().orEmpty()
        check(exitCode == 0 && value.isNotEmpty()) { "${script.name} failed in container C: $output" }
        value.also { resolved[script.path] = it }
    }

    /**
     * Removes every path. @param required whether a path that is still there fails the bake; a runtime path that is
     * a mount point, such as the SSH agent's socket, cannot be removed, and the commit leaves it out anyway.
     */
    suspend fun removePaths(paths: List<String>, required: Boolean) = mustPass(
        CommonScripts.removePaths,
        mapOf("PATHS_TO_REMOVE" to paths.distinct().joinToString("\n"), "REQUIRE_REMOVAL" to required.toString()),
    )

    /**
     * The content of [path] in the bake's container, or `null` when it cannot be read within [installTimeout]. Unlike [run],
     * this never logs what it reads, so it is the way to look into a file that may hold a credential.
     */
    suspend fun readFile(path: String): String? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(installTimeout) {
            containerService.runScriptInContainer(container, "cat -- \"${'$'}FILE\"", shell = DockerContainerService.Shell.STDIN, env = mapOf("FILE" to path))
        }
    }?.takeIf { it.exitCode == 0 }?.output

    /** Writes the resource at [resource] to [path] in the bake's container. @throws BakeFailedException on a timeout */
    suspend fun install(resource: String, path: String) {
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(installTimeout) { containerService.writeFileInContainer(container, path, bakeResource(resource)) }
        } ?: throw BakeFailedException("Installing $path did not finish within $installTimeout")
        logger.info { "  installed $path" }
    }

    companion object {
        /** @param installTimeout how long writing one of the files the bake installs may take */
        suspend fun start(
            container: DockerContainer,
            containerService: DockerContainerService,
            workDir: String,
            installTimeout: Duration = 60.seconds,
        ): BakeSteps {
            val home = BakeSteps(container, containerService, home = "", workDir).resolve(CommonScripts.resolveHome)
            return BakeSteps(container, containerService, home, workDir, installTimeout)
        }
    }
}

/** The key of a value kept in [BakeSteps] for one bake. */
internal class BakeValue<T : Any>(val name: String)

internal object CommonScripts {
    val resolveHome = BakeScript("common/resolve-home.sh", 1.minutes)
    val listProjectRoot = BakeScript("common/list-project-root.sh", 1.minutes)
    val deleteTestReports = BakeScript("common/delete-test-reports.sh", 5.minutes)
    val deleteClasspathIndex = BakeScript("common/delete-classpath-index.sh", 5.minutes)
    val reportTreeChanges = BakeScript("common/report-tree-changes.sh", 5.minutes)
    val stopProcesses = BakeScript("common/stop-processes.sh", 5.minutes)
    val removeGeneratedCredentialFiles = BakeScript("common/remove-generated-credential-files.sh", 5.minutes)
    val removePaths = BakeScript("common/remove-paths.sh", 5.minutes)
    val removeTemporaryLogs = BakeScript("common/remove-temporary-logs.sh", 1.minutes)
    val resolveUserIds = BakeScript("common/resolve-user-ids.sh", 1.minutes)
    val prepareHarborDirectories = BakeScript("common/prepare-harbor-directories.sh", 1.minutes)
    val checkHarborDirectories = BakeScript("common/check-harbor-directories.sh", 1.minutes)
}

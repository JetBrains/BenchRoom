package org.jetbrains.research.benchmark.assistant.housekeeping

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/** A [CacheTargetConfig] with its paths resolved. Sizes in KiB, like `du -k`. */
data class CacheTarget(
    val name: String,
    val source: Source,
    /** Relative to the volume or path; empty for all of it. */
    val subdir: String = "",
    /** Relative to [subdir]. */
    val exclude: List<String> = emptyList(),
    val limitKb: Long? = null,
    val cleanupScript: Path? = null,
    val stopWhenOver: Boolean = true,
) {
    sealed interface Source {
        data class Volume(val name: String) : Source
        data class HostPath(val path: Path) : Source
        data class Docker(val kind: DockerDataKind) : Source
    }

    val cleanable: Boolean get() = cleanupScript != null && limitKb != null

    companion object {
        private const val KB_PER_GB = 1024L * 1024L

        /** The targets of [config]; @throws IllegalArgumentException listing every problem ([problems]). */
        fun resolve(config: CacheHousekeepingConfig, docker: DockerConfig, baseDir: Path): List<CacheTarget> {
            val problems = problems(config, docker, baseDir)
            require(problems.isEmpty()) { "cache_housekeeping: ${problems.joinToString("; ")}" }
            return config.targets.map { target ->
                val source = target.volume?.let { Source.Volume(it) }
                    ?: target.path?.let { Source.HostPath(hostPath(it, baseDir)) }
                    ?: Source.Docker(target.docker!!)
                CacheTarget(
                    name = target.name,
                    source = source,
                    subdir = target.subdir?.let(::normalizedCacheDir).orEmpty(),
                    exclude = outermost(target.exclude.map(::normalizedCacheDir)),
                    limitKb = target.maxGb?.let { (it * KB_PER_GB).toLong() },
                    cleanupScript = target.cleanup?.let { baseDir.resolve(it) },
                    stopWhenOver = target.stopWhenOver,
                )
            }
        }

        /**
         * Everything wrong with [config] for this docker config: the checks of the config itself, then that a path
         * exists on the host or is a bind mount that BenchRoom creates, and that a cleanup script is a file.
         */
        fun problems(config: CacheHousekeepingConfig, docker: DockerConfig, baseDir: Path): List<String> =
            config.problems(docker) + config.targets.flatMap { hostProblems(it, docker, baseDir) }

        private fun hostProblems(target: CacheTargetConfig, docker: DockerConfig, baseDir: Path): List<String> = buildList {
            target.cleanup?.let { if (!baseDir.resolve(it).isRegularFile()) add("${target.label}: cleanup script $it does not exist") }
            target.path?.let { path ->
                val createdByMount = docker.mounts.any { it.type == MountType.BIND && it.createIfNotExists && it.machinePath == path }
                if (!createdByMount && !Files.exists(hostPath(path, baseDir))) add("${target.label}: ${hostPath(path, baseDir)} does not exist")
            }
        }

        // The measurement and the scripts subtract the size of each excluded directory: one inside another, or listed
        // twice, would be subtracted twice. The scripts keep what is inside an excluded directory anyway
        private fun outermost(dirs: List<String>): List<String> = dirs.distinct().filter { dir ->
            dirs.none { other -> dir.startsWith("$other/") }
        }

        // Same `~` expansion as the bind mounts (DockerMountBuilder)
        private fun hostPath(path: String, baseDir: Path): Path =
            baseDir.resolve(path.replace("~", System.getProperty("user.home"))).normalize()
    }
}

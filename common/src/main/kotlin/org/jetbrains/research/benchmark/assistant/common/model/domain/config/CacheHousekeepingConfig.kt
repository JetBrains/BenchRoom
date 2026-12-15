package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Keeps the caches that validation leaves on the machine within limits. Before each task the pipeline measures every
 * target and runs its cleanup script when the target is over its `max_gb`; when less than `reserve_gb` stays free, it
 * cleans every target, cheapest to rebuild first. BenchRoom decides when, the preset's scripts decide what is deleted.
 * Off unless [enabled].
 *
 * It assumes that this pipeline process is the only one that uses these caches: it runs between two tasks of one
 * process and does not know about a second process on the same Docker host.
 */
@Serializable
data class CacheHousekeepingConfig(
    @SerialName("enabled")
    val enabled: Boolean = false,
    /** Kept free on the disk that holds Docker's data; below it every target is cleaned, and the run stops if that is not enough. */
    @SerialName("reserve_gb")
    val reserveGb: Double = 0.0,
    /** Image of the short-lived containers that measure and clean the targets: needs sh, du, df and GNU find. */
    @SerialName("helper_image")
    val helperImage: String = "ubuntu:24.04",
    /** In the order they are cleaned when the reserve is not kept: cheapest to rebuild first. */
    @SerialName("targets")
    val targets: List<CacheTargetConfig> = emptyList(),
)

/** One thing on disk with its own limit and cleanup: in exactly one of [volume], [path] or [docker]. */
@Serializable
data class CacheTargetConfig(
    /** Name in the log; unique among the targets. */
    @SerialName("name")
    val name: String,
    /** Name of a Docker volume of the docker.json mounts. */
    @SerialName("volume")
    val volume: String? = null,
    /** A host path, e.g. a bind mount source; `~` is the home directory. */
    @SerialName("path")
    val path: String? = null,
    /**
     * Docker's own data: images through `docker system df`, the build cache of the current buildx builder through
     * `docker buildx du`; its cleanup script runs on the host with the docker CLI.
     */
    @SerialName("docker")
    val docker: DockerDataKind? = null,
    /** A directory inside [volume] or [path], e.g. `sample-workspace/bazel-disk-cache`; the whole volume or path if absent. */
    @SerialName("subdir")
    val subdir: String? = null,
    /** Directories inside [subdir] that are not counted, usually other targets nested in this one. */
    @SerialName("exclude")
    val exclude: List<String> = emptyList(),
    /** Without a limit the target is only measured and logged. Scratch that every task creates again takes a small one, e.g. `1`. */
    @SerialName("max_gb")
    val maxGb: Double? = null,
    /** The script that frees the target, relative to the working directory; see docs/collection-pipeline-config.md. */
    @SerialName("cleanup")
    val cleanup: String? = null,
    /**
     * False: a target still over its limit after the last cleanup level is logged and the run goes on, so only
     * [CacheHousekeepingConfig.reserveGb] can stop it. For a target the cleanup cannot fully reach, e.g. Docker's images,
     * which also count base images and other tools' images.
     */
    @SerialName("stop_when_over")
    val stopWhenOver: Boolean = true,
)

@Serializable
enum class DockerDataKind {
    @SerialName("images")
    IMAGES,

    @SerialName("build_cache")
    BUILD_CACHE,
}

/**
 * What is wrong with this housekeeping for [docker], judged from the config alone, so the orchestrator can check it too.
 * A volume is one of the mounts (Docker creates it on first use). The pipeline also checks the cleanup scripts and the
 * host paths on its machine (CacheTarget.problems).
 */
fun CacheHousekeepingConfig.problems(docker: DockerConfig): List<String> = buildList {
    if (reserveGb < 0) add("reserve_gb must not be negative")
    if (helperImage.isBlank()) add("helper_image is blank")
    targets.groupBy { it.name }.filter { it.value.size > 1 }.keys.forEach { add("target name $it is used more than once") }
    for (target in targets) addAll(target.problems())
    addAll(unmountedVolumeProblems(docker))
}

/**
 * One problem per volume, as several targets usually share one, in words that also fit the website's preset editor,
 * where a user who deleted the mount sees it.
 */
private fun CacheHousekeepingConfig.unmountedVolumeProblems(docker: DockerConfig): List<String> {
    val mounted = docker.mounts.filter { it.type == MountType.VOLUME }.map { it.machinePath }.toSet()
    return targets.filter { it.hasOneSource }.groupBy { it.volume }
        .filterKeys { volume -> volume != null && volume !in mounted }
        .map { (volume, users) ->
            val names = users.map { it.label }
            val subject = if (names.size == 1) "target ${names.single()} cleans" else "targets ${names.joinToString()} clean"
            "$subject the Docker volume $volume, which is not one of the preset's volume mounts"
        }
}

/** How the problems of this target name it. */
val CacheTargetConfig.label: String get() = name.ifBlank { "a target without a name" }

/** [dir] as the housekeeping compares it: without surrounding whitespace, a leading `./` or a trailing `/`. */
fun normalizedCacheDir(dir: String): String = dir.trim().removePrefix("./").trimEnd('/')

private val CacheTargetConfig.hasOneSource: Boolean get() = listOfNotNull(volume, path, docker).size == 1

private fun CacheTargetConfig.problems(): List<String> = buildList {
    if (name.isBlank()) add("a target needs a name")
    if (!hasOneSource) {
        add("$label: needs exactly one of volume, path, docker")
        return@buildList
    }
    if (docker != null && (subdir != null || exclude.isNotEmpty())) {
        add("$label: subdir and exclude are only for a volume or a path")
    }
    (listOfNotNull(subdir) + exclude).forEach { dir ->
        if (!isRelativeDir(dir)) add("$label: $dir must be a relative directory without '.', '..', ':' or '|'")
        // The scripts match paths against TARGET and EXCLUDE as find and case patterns
        if (dir.any { it in "*?[" }) add("$label: $dir must not contain '*', '?' or '['")
    }
    // EXCLUDE gives them to the cleanup script separated by spaces
    exclude.filter { dir -> dir.any { it.isWhitespace() } }.forEach { dir ->
        add("$label: excluded directory $dir must not contain whitespace")
    }
    when (val max = maxGb) {
        null -> if (cleanup != null) add("$label: a cleanup needs max_gb")
        else -> if (max < 0) add("$label: max_gb must not be negative")
    }
}

// The measuring script splits its arguments on ':' and '|'; a '.' part is the directory itself to the measurement but
// not to the cleanup scripts, which compare paths as text
private fun isRelativeDir(dir: String): Boolean {
    val parts = normalizedCacheDir(dir).split('/')
    return dir.isNotBlank() && !dir.startsWith("/") && parts.none { it == "." || it == ".." || it.isEmpty() } && ':' !in dir && '|' !in dir
}

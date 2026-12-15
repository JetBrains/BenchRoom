package org.jetbrains.research.benchmark.assistant.docker.content.bake

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.docker.dockerImageCachePath
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val logger = LoggerFactory.createFileLogger()

/**
 * The part of the bake for an image that runs its own Docker daemon, whatever build tools the project uses. The
 * daemon's storage is a volume, which `docker commit` leaves out, so its images are kept in a cache file the init
 * script loads on start.
 */
internal object DockerInDockerBake {
    private val pullDockerfileBases = BakeScript("docker/pull-dockerfile-bases.sh", 100.minutes)
    private val saveDockerCache = BakeScript("docker/save-docker-cache.sh", 100.minutes)
    private val logOutOfRegistries = BakeScript("docker/log-out-of-registries.sh", 30.seconds)

    val stopCommands = listOf("docker-compose down")

    val runtimeState = listOf(
        "/var/run/docker.sock", "/var/run/docker.pid", "/var/run/docker/containerd", "/var/run/containerd", "/var/log/dockerd.log",
    )

    /** Fills the cache; a failure costs the image some warmth, not its use, so it does not fail the bake. */
    suspend fun beforeScrub(bake: BakeSteps) {
        if (bake.run(pullDockerfileBases).first != 0) logger.warning { "Pre-pulling the Dockerfile FROM images failed (non-fatal)" }
        if (bake.run(saveDockerCache, mapOf("DOCKER_CACHE" to dockerImageCachePath)).first != 0) {
            logger.warning { "Saving the Docker-in-Docker cache failed (non-fatal)" }
        }
    }

    suspend fun logOut(bake: BakeSteps) {
        bake.run(logOutOfRegistries)
    }
}

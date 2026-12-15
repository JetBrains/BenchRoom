package org.jetbrains.research.benchmark.assistant.housekeeping

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `docker-build-cache.sh` on the build cache that the pipeline's own build command leaves (`docker buildx build -t
 * <tag> --load <context>`, as in `DockerContainerService.runImageBuild`), in an isolated Docker daemon (Docker in
 * Docker), so that the cache of the machine running the tests is never touched. The script and the builds run with the
 * docker CLI next to that daemon, as the script runs next to the pipeline's daemon. Builds are `FROM scratch`: no pulls.
 */
@Tag("docker")
class DockerBuildCacheCleanupTest {

    private val daemon = "benchroom-housekeeping-dind-${UUID.randomUUID().toString().take(8)}"
    private val script = Path.of("..", "docker", "cleanup", "docker-build-cache.sh").toAbsolutePath().normalize().readText()

    @BeforeEach
    fun startDaemon() {
        check(docker("run", "-d", "--privileged", "--name", daemon, "-e", "DOCKER_TLS_CERTDIR=", DIND_IMAGE).first == 0)
        repeat(60) {
            if (docker("exec", daemon, "docker", "info").first == 0) return
            Thread.sleep(500)
        }
        error("The Docker daemon in $daemon did not start")
    }

    @AfterEach
    fun removeDaemon() {
        docker("rm", "-f", "-v", daemon)
    }

    @Test
    fun `level 1 removes what was not used within the window and keeps the rest, level 2 removes all, images stay`() {
        build("old")
        // Older than the window of 15 s, with room for the build below
        Thread.sleep(20_000)
        build("new")
        // As docker-images.sh does at level 1 with the per-task images: a cache record an image still uses is not pruned
        inDaemon("docker image rm old")

        cleanUp(level = 1, "KEEP_USED_WITHIN" to "15s")
        assertEquals(setOf("COPY marker-new.txt /"), copySteps(), "level 1 keeps only the recent build")

        cleanUp(level = 2)
        assertEquals(0, buildCacheKb())
        assertEquals(emptySet(), copySteps())
        assertTrue(inDaemon("docker image ls --format '{{.Repository}}'").lines().contains("new"), "the image itself stays")
    }

    @Test
    fun `the cleanup and the measurement reach a docker-container builder that docker buildx build uses`() {
        // The current builder for every later `docker buildx` command in the daemon's container
        inDaemon("docker buildx create --name isolated --driver docker-container --use && docker buildx inspect --bootstrap")
        build("in-builder")
        assertEquals(setOf("COPY marker-in-builder.txt /"), copySteps())
        assertTrue(buildCacheKb() > 0, "housekeeping measures the cache of the builder in use")
        assertTrue(
            inDaemon("docker system df --format '{{.Type}} {{.Size}}'").lines().contains("Build Cache 0B"),
            "docker system df sees only the daemon's own builder, which this build did not use",
        )

        cleanUp(level = 2)

        assertEquals(emptySet(), copySteps(), "docker builder prune would have left them")
        assertEquals(0, buildCacheKb())
    }

    /** The pipeline's build command on a `FROM scratch` image whose only layer is one file. */
    private fun build(name: String) = inDaemon(
        """
        mkdir -p /build/$name && cd /build/$name && echo $name > marker-$name.txt
        printf 'FROM scratch\nCOPY marker-$name.txt /\n' > Dockerfile
        docker buildx build -t $name --load /build/$name
        """.trimIndent(),
    )

    private fun cleanUp(level: Int, vararg env: Pair<String, String>) {
        val vars = (listOf("LEVEL" to "$level", "SIZE_KB" to "1", "LIMIT_KB" to "1") + env).flatMap { (key, value) -> listOf("-e", "$key=$value") }
        val (exitCode, output) = docker("exec", *vars.toTypedArray(), daemon, "sh", "-c", script)
        check(exitCode == 0) { "docker-build-cache.sh at level $level failed: $output" }
    }

    /** The build steps in the cache of the current builder, from `docker buildx du --verbose`. */
    private fun copySteps(): Set<String> = inDaemon("docker buildx du --verbose").lines()
        .filter { it.startsWith("Description:") }
        .map { it.removePrefix("Description:").trim().substringAfter("] ") }
        .filter { it.startsWith("COPY ") }
        .toSet()

    /** What housekeeping measures for the build cache. */
    private fun buildCacheKb(): Long = DockerDiskProbe.parseBuildxDu(inDaemon("docker buildx du")) ?: error("no total")

    private fun inDaemon(script: String): String {
        val (exitCode, output) = docker("exec", daemon, "sh", "-c", "set -e\n$script")
        check(exitCode == 0) { output }
        return output
    }

    private fun docker(vararg args: String): Pair<Int, String> {
        val process = ProcessBuilder(listOf("docker") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    private companion object {
        const val DIND_IMAGE = "docker:27.5-dind"
    }
}

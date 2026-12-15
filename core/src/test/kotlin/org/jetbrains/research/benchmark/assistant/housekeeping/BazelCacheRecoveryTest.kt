package org.jetbrains.research.benchmark.assistant.housekeeping

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Tag
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The cleanup scripts preserve caches that Bazel can recover from: real Bazel 9.1 builds
 * and tests a workspace as a non-root container user, the scripts clean caches as root through
 * DockerDiskProbe, and the next build still runs the test and passes. These sample caches use
 * workspace-style paths and need network access for Bazel and its modules.
 */
@Tag("docker")
class BazelCacheRecoveryTest {

    private val probe = DockerDiskProbe(HELPER_IMAGE)
    private val volume = "benchroom-housekeeping-bazel-test-${UUID.randomUUID().toString().take(8)}"

    // The cleanup scripts are in the repository root; tests run in the module directory.
    private val cleanupDir = Path.of("..", "docker", "cleanup").toAbsolutePath().normalize()

    // The targets of the cache-housekeeping preset, with limits that every cleanup is over
    private val outputBases = target("output-bases", "sample-workspace/bazel-output", "bazel-output-bases.sh", exclude = listOf("cache"))
    private val diskCache = target("disk-cache", "sample-workspace/bazel-disk-cache", "bazel-disk-cache.sh")
    private val repositoryCache = target("repository-cache", "sample-workspace/bazel-output/cache", "bazel-repository-cache.sh")

    @AfterEach
    fun removeVolume() {
        docker("volume", "rm", "-f", volume)
    }

    @Test
    fun `after each cleanup level of each Bazel cache the next build runs the test and passes`() = runBlocking {
        buildImage()
        assertTestPasses("first build")

        for (level in 1..CacheHousekeeping.MAX_LEVEL) {
            for (target in listOf(outputBases, diskCache, repositoryCache)) {
                assertTrue(probe.clean(target, level, sizeKb = 1, limitKb = 1), "cleanup of ${target.name} at level $level")
                assertTestPasses("after level $level of ${target.name}")
            }
        }
    }

    @Disabled(
        "Flaky on CI: re-fetching after the repository cache is deleted downloads from github.com, which answers " +
            "504 Gateway Time-out. The required dependency archive host may be intermittently unavailable."
    )
    @Test
    fun `an output base whose external repositories point into a deleted repository cache is fetched again`() = runBlocking {
        buildImage()
        assertTestPasses("first build")
        assertEquals("exists", inBazel(LINK_TARGET), "external/rules_shell+ links into the repository contents cache")

        // Only the repository cache: the output base and its links stay
        assertTrue(probe.clean(repositoryCache, level = 2, sizeKb = 1, limitKb = 1))
        assertEquals("dangling", inBazel(LINK_TARGET))

        assertTestPasses("after level 2 of the repository cache")
        assertEquals("exists", inBazel(LINK_TARGET), "Bazel fetched the repository again")
    }

    private fun target(name: String, subdir: String, script: String, exclude: List<String> = emptyList()) =
        CacheTarget(name, CacheTarget.Source.Volume(volume), subdir, exclude, limitKb = 1, cleanupScript = cleanupDir.resolve(script))

    /** Each build in a new container and a new Bazel server, as each task: housekeeping runs while none is running. */
    private fun assertTestPasses(step: String) {
        val output = inBazel("bazel test --nocache_test_results //:check 2>&1; status=$?; bazel shutdown; exit ${'$'}status")
        assertTrue(Regex("""//:check\s+PASSED""").containsMatchIn(output), "$step:\n${output.takeLast(3000)}")
    }

    private fun inBazel(script: String): String {
        val (exitCode, output) = docker("run", "--rm", "-v", "$volume:/home/agent/.cache", IMAGE, "sh", "-c", script)
        check(exitCode == 0 || script.startsWith("bazel")) { output }
        return output.trim()
    }

    private fun buildImage() {
        val context = Paths.get(javaClass.getResource("/dockerfiles/bazel-cache")!!.toURI())
        val (exitCode, output) = docker("build", "-t", IMAGE, context.toString())
        check(exitCode == 0) { output.takeLast(3000) }
    }

    private fun docker(vararg args: String): Pair<Int, String> {
        val process = ProcessBuilder(listOf("docker") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    private companion object {
        const val IMAGE = "benchroom-housekeeping-bazel-test"
        const val HELPER_IMAGE = "ubuntu:24.04"

        // Whether external/rules_shell+ of the one output base points to a directory that exists
        const val LINK_TARGET = """
            base=$(ls -d /home/agent/.cache/sample-workspace/bazel-output/*/ | grep -v -e /cache/ -e /install/ | head -1)
            if [ -e "$(readlink "${'$'}{base}external/rules_shell+")" ]; then echo exists; else echo dangling; fi
        """
    }
}

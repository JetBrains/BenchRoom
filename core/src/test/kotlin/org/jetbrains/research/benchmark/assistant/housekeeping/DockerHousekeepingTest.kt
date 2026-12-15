package org.jetbrains.research.benchmark.assistant.housekeeping

import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheTargetConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerDataKind
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerImageConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Against the local Docker daemon, with throwaway volumes laid out like the cache of the `sample-cache` preset
 * (`/home/agent/.cache` of a task container) and the preset's cleanup scripts (docker/cleanup/). Nothing outside the
 * volumes and images this test creates is touched.
 */
@Tag("docker")
class DockerHousekeepingTest {

    private val image = "ubuntu:24.04"
    private val probe = DockerDiskProbe(image)
    private val prefix = "benchroom-housekeeping-test-${UUID.randomUUID().toString().take(8)}"
    private val volumes = mutableListOf<String>()
    private val images = mutableListOf<String>()

    // The cleanup scripts are in the repository root; tests run in the module directory.
    private val cleanupDir = Path.of("..", "docker", "cleanup").toAbsolutePath().normalize()

    @AfterEach
    fun removeThrowaways() {
        volumes.forEach { docker("volume", "rm", "-f", it) }
        images.forEach { docker("image", "rm", "-f", it) }
    }

    // --- the cache of a task container after a few sample tasks, at a small scale -------------------------------

    /**
     * `sample-workspace/bazel-output` is sample's --output_user_root (one output base per workspace path, the install base,
     * the repository cache in cache/), `sample-workspace/bazel-disk-cache` its --disk_cache; `sample-bazel-plugin-tests`,
     * `sample-bazel-plugin-tests-alt` and `bazel/_bazel_agent` are left by the Bazel servers of the Bazel plugin tests;
     * `bazelisk` is not a target. Owned by the container user (1001), with read-only directories as Bazel leaves them.
     * Files are 100 KiB; the disk cache and the archives of the repository cache have one old and one new file each.
     */
    private fun sampleCache(): String = volume(
        "cache",
        """
        f() { mkdir -p "${'$'}(dirname "/v/${'$'}1")"; head -c 102400 /dev/urandom > "/v/${'$'}1"; }
        old() { f "${'$'}1"; touch -d @1000000000 "/v/${'$'}1"; }
        old sample-workspace/bazel-disk-cache/cas/aa/old1; old sample-workspace/bazel-disk-cache/cas/ab/old2
        f sample-workspace/bazel-disk-cache/cas/ac/new1; f sample-workspace/bazel-disk-cache/ac/ad/new2
        old sample-workspace/bazel-output/cache/repos/v1/content_addressable/sha256/old/file
        f sample-workspace/bazel-output/cache/repos/v1/content_addressable/sha256/new/file
        f sample-workspace/bazel-output/cache/repos/v1/contents/rules_python/file
        f sample-workspace/bazel-output/eab0d6/execroot/_main/bazel-out/jvm-fastbuild/bin/out.jar
        f sample-workspace/bazel-output/eab0d6/action_cache/filename_index_v0
        f sample-workspace/bazel-output/eab0d6/external/rules_jvm/BUILD
        f sample-workspace/bazel-output/6eb7c2/execroot/_main/bazel-out/x
        f sample-workspace/bazel-output/6eb7c2/external/other/BUILD
        f sample-workspace/bazel-output/install/4f2d/embedded_tools/file
        f sample-bazel-plugin-tests/redcodes_1/out
        f sample-bazel-plugin-tests-alt/redcodes_2/out
        f bazel/_bazel_agent/91ce/execroot/_main/out
        f bazelisk/downloads/bazel
        chown -R 1001:1001 /v
        chmod -R a-w /v/sample-workspace/bazel-output/eab0d6/execroot /v/bazel/_bazel_agent/91ce/execroot
        """.trimIndent(),
    )

    private fun cacheTarget(volume: String, name: String, subdir: String, maxKb: Long?, script: String?, exclude: List<String> = emptyList()) =
        CacheTarget(name, CacheTarget.Source.Volume(volume), subdir, exclude, maxKb, script?.let { cleanupDir.resolve(it) })

    private fun diskCache(volume: String, maxKb: Long = 300) =
        cacheTarget(volume, "disk-cache", "sample-workspace/bazel-disk-cache", maxKb, "bazel-disk-cache.sh")

    private fun repositoryCache(volume: String, maxKb: Long = 300) =
        cacheTarget(volume, "repository-cache", "sample-workspace/bazel-output/cache", maxKb, "bazel-repository-cache.sh")

    private fun outputBases(volume: String, maxKb: Long = 300) =
        cacheTarget(volume, "output-bases", "sample-workspace/bazel-output", maxKb, "bazel-output-bases.sh", exclude = listOf("cache"))

    private fun nested(volume: String, name: String, subdir: String) =
        cacheTarget(volume, name, subdir, 1024, "bazel-nested-workspaces.sh")

    private fun files(volume: String): Set<String> =
        docker("run", "--rm", "-v", "$volume:/v", image, "sh", "-c", "cd /v && find . -type f | sed 's|^./||' | sort")
            .second.lines().filter { it.isNotBlank() }.toSet()

    private fun dirs(volume: String): Set<String> =
        docker("run", "--rm", "-v", "$volume:/v", image, "sh", "-c", "cd /v && find . -mindepth 1 -type d | sed 's|^./||' | sort")
            .second.lines().filter { it.isNotBlank() }.toSet()

    private fun clean(target: CacheTarget, level: Int) = runBlocking {
        assertTrue(probe.clean(target, level, sizeKb = 0, limitKb = target.limitKb!!), "cleanup of ${target.name} at level $level")
    }

    // --- measuring ------------------------------------------------------------------------------------------------

    @Test
    fun `measures each target of one volume on its own, without the directories it excludes`() = runBlocking {
        val volume = sampleCache()
        val targets = listOf(
            diskCache(volume),
            repositoryCache(volume),
            outputBases(volume),
            nested(volume, "nested-output-bases", "bazel"),
            cacheTarget(volume, "cache-volume", "", null, null),
            cacheTarget(volume, "not-there", "example/no-such-project", null, null),
        )

        val sizes = probe.measure(targets).sizesKb

        // 100 KiB files plus directory blocks
        assertTrue(sizes.getValue("disk-cache")!! in 400L..480L, sizes.toString())
        assertTrue(sizes.getValue("repository-cache")!! in 300L..400L, sizes.toString())
        // 6 files outside cache/: the repository cache is not counted twice
        assertTrue(sizes.getValue("output-bases")!! in 600L..760L, sizes.toString())
        assertTrue(sizes.getValue("nested-output-bases")!! in 100L..140L, sizes.toString())
        assertTrue(sizes.getValue("cache-volume")!! >= 1700L, sizes.toString())
        assertNull(sizes.getValue("not-there"))
    }

    @Test
    fun `an excluded directory inside another one, or listed twice, is not subtracted twice by the measurement or the scripts`() = runBlocking {
        val volume = volume(
            "nested-excludes",
            """
            f() { mkdir -p "${'$'}(dirname "/v/${'$'}1")"; head -c 102400 /dev/urandom > "/v/${'$'}1"; }
            f dc/cache/repo/candela/a; f dc/cache/repo/b
            f dc/old1; touch -d @1000000000 /v/dc/old1; f dc/old2; touch -d @1000000001 /v/dc/old2
            f dc/new1; f dc/new2
            """.trimIndent(),
        )
        val config = CacheHousekeepingConfig(
            enabled = true,
            targets = listOf(
                CacheTargetConfig(
                    "disk-cache", volume = volume, subdir = "dc", exclude = listOf("cache/repo/candela", "cache/repo", "./cache/repo/"),
                    maxGb = 300.0 / (1024 * 1024), cleanup = "bazel-disk-cache.sh",
                ),
            ),
        )
        val mounts = listOf(MountConfig(volume, "/home/agent/.cache", createIfNotExists = false, type = MountType.VOLUME))
        val docker = DockerConfig(DockerImageConfig("", "image", agentExplanation = null, buildPlatform = null), mounts, postCloneScript = null, isDockerInDocker = false)
        val target = CacheTarget.resolve(config, docker, cleanupDir).single()

        // The 4 files outside cache/repo, plus directory blocks; cache/repo/candela subtracted twice would leave about 300
        val sizeKb = probe.measure(listOf(target)).sizesKb.getValue("disk-cache")!!
        assertTrue(sizeKb in 400L..480L, "$sizeKb KiB")

        // Limit 300 KiB: down to 240 KiB, so both old entries go; a size 100 KiB too small would stop after the first
        clean(target, level = 1)
        assertEquals(setOf("dc/cache/repo/candela/a", "dc/cache/repo/b", "dc/new1", "dc/new2"), files(volume))
    }

    @Test
    fun `measures a host path and the free space, and reports a missing volume without creating it`(@TempDir dir: Path) = runBlocking {
        dir.resolve("sub").createDirectories().resolve("file").writeBytes(ByteArray(2_000_000))
        val missing = "$prefix-missing".also { volumes.add(it) }

        val measurement = probe.measure(
            listOf(
                CacheTarget("host", CacheTarget.Source.HostPath(dir), subdir = "sub"),
                CacheTarget("missing", CacheTarget.Source.Volume(missing)),
            )
        )

        assertTrue(measurement.sizesKb.getValue("host")!! >= 1900, measurement.toString())
        assertNull(measurement.sizesKb.getValue("missing"))
        assertTrue(measurement.freeKb > 0, measurement.toString())
        assertFalse(docker("volume", "inspect", missing).first == 0, "measuring must not create the volume")
    }

    @Test
    fun `measures Docker's images and build cache`() = runBlocking {
        val sizes = probe.measure(
            listOf(
                CacheTarget("images", CacheTarget.Source.Docker(DockerDataKind.IMAGES)),
                CacheTarget("build-cache", CacheTarget.Source.Docker(DockerDataKind.BUILD_CACHE)),
            )
        ).sizesKb

        // The helper image is there at least
        assertTrue(sizes.getValue("images")!! > 0, sizes.toString())
        assertTrue(sizes.getValue("build-cache")!! >= 0, sizes.toString())
    }

    // --- the cleanup scripts on the sample cache ----------------------------------------------------------------

    @Test
    fun `disk cache - level 1 removes the oldest entries down to 80 percent of the limit, level 2 everything`() {
        val volume = sampleCache()
        val before = files(volume)

        // 4 entries of 100 KiB, limit 300 KiB: down to 240 KiB, so the two old ones go
        clean(diskCache(volume), level = 1)
        val afterLevel1 = files(volume)
        assertEquals(
            before - setOf("sample-workspace/bazel-disk-cache/cas/aa/old1", "sample-workspace/bazel-disk-cache/cas/ab/old2"),
            afterLevel1,
        )

        clean(diskCache(volume), level = 2)
        assertEquals(afterLevel1.filterNot { it.startsWith("sample-workspace/bazel-disk-cache/") }.toSet(), files(volume))
        assertTrue("sample-workspace/bazel-disk-cache" in dirs(volume), "the mount point of the cache stays")
    }

    @Test
    fun `repository cache - level 1 removes the oldest archives and keeps the repo contents, level 2 everything`() {
        val volume = sampleCache()
        val before = files(volume)

        // 3 files of 100 KiB and the directories, limit 300 KiB: down to 240 KiB; only archives go, the old one first
        clean(repositoryCache(volume), level = 1)
        assertEquals(before - "sample-workspace/bazel-output/cache/repos/v1/content_addressable/sha256/old/file", files(volume))

        clean(repositoryCache(volume), level = 2)
        assertEquals(before.filterNot { it.startsWith("sample-workspace/bazel-output/cache/") }.toSet(), files(volume))
    }

    @Test
    fun `output bases - level 1 is bazel clean (external stays), level 2 is expunge, the repository cache stays`() {
        val volume = sampleCache()
        val before = files(volume)

        clean(outputBases(volume), level = 1)
        val afterLevel1 = files(volume)
        assertEquals(
            before - setOf(
                "sample-workspace/bazel-output/eab0d6/execroot/_main/bazel-out/jvm-fastbuild/bin/out.jar",
                "sample-workspace/bazel-output/eab0d6/action_cache/filename_index_v0",
                "sample-workspace/bazel-output/6eb7c2/execroot/_main/bazel-out/x",
                "sample-workspace/bazel-output/install/4f2d/embedded_tools/file",
            ),
            afterLevel1,
            "execroot (read-only as Bazel leaves it) and action_cache of each output base, and the install base",
        )

        clean(outputBases(volume), level = 2)
        assertEquals(
            afterLevel1 - setOf("sample-workspace/bazel-output/eab0d6/external/rules_jvm/BUILD", "sample-workspace/bazel-output/6eb7c2/external/other/BUILD"),
            files(volume),
        )
        assertTrue(files(volume).containsAll(before.filter { it.startsWith("sample-workspace/bazel-output/cache/") }), "the excluded repository cache stays")
    }

    @Test
    fun `nested Bazel workspaces of the plugin tests are removed whole, the rest of the cache stays`() {
        val volume = sampleCache()
        val before = files(volume)

        clean(nested(volume, "sample-bazel-plugin-tests", "sample-bazel-plugin-tests"), level = 1)
        clean(nested(volume, "sample-bazel-plugin-tests-alt", "sample-bazel-plugin-tests-alt"), level = 1)
        clean(nested(volume, "nested-output-bases", "bazel"), level = 1)

        assertEquals(
            before - setOf("sample-bazel-plugin-tests/redcodes_1/out", "sample-bazel-plugin-tests-alt/redcodes_2/out", "bazel/_bazel_agent/91ce/execroot/_main/out"),
            files(volume),
        )
    }

    @Test
    fun `every cleanup script keeps the excluded directories, also nested ones and the one where it searches`() {
        val volume = sampleCache()
        val before = files(volume)
        fun under(vararg dirs: String) = before.filter { file -> dirs.any { file.startsWith("$it/") } }.toSet()

        // Without old1 the disk cache is 300 KiB: down to 240 KiB, so only old2 goes; level 2 everything else
        val disk = cacheTarget(volume, "disk-cache", "sample-workspace/bazel-disk-cache", 300, "bazel-disk-cache.sh", exclude = listOf("cas/aa"))
        clean(disk, level = 1)
        assertEquals(before - "sample-workspace/bazel-disk-cache/cas/ab/old2", files(volume))
        clean(disk, level = 2)
        assertEquals(under("sample-workspace/bazel-disk-cache/cas/aa"), files(volume).filter { it.startsWith("sample-workspace/bazel-disk-cache/") }.toSet())

        // The archives are inside the excluded directory: level 1 deletes nothing, level 2 only the rest
        val repository = cacheTarget(volume, "repository-cache", "sample-workspace/bazel-output/cache", 1, "bazel-repository-cache.sh", exclude = listOf("repos/v1/content_addressable"))
        clean(repository, level = 1)
        assertTrue(files(volume).containsAll(under("sample-workspace/bazel-output/cache")))
        clean(repository, level = 2)
        assertEquals(
            under("sample-workspace/bazel-output/cache/repos/v1/content_addressable"),
            files(volume).filter { it.startsWith("sample-workspace/bazel-output/cache/") }.toSet(),
        )

        // A directory in one output base, and a whole output base, whose execroot/ level 1 must not reach either
        val outputBases = cacheTarget(volume, "output-bases", "sample-workspace/bazel-output", 1, "bazel-output-bases.sh", exclude = listOf("cache", "eab0d6/execroot", "6eb7c2"))
        clean(outputBases, level = 1)
        assertTrue("sample-workspace/bazel-output/eab0d6/execroot/_main/bazel-out/jvm-fastbuild/bin/out.jar" in files(volume))
        assertFalse("sample-workspace/bazel-output/eab0d6/action_cache/filename_index_v0" in files(volume), "the rest of that base is cleaned")
        assertTrue("sample-workspace/bazel-output/6eb7c2/execroot/_main/bazel-out/x" in files(volume), "the excluded base keeps its execroot")
        clean(outputBases, level = 2)
        assertEquals(
            under("sample-workspace/bazel-output/cache/repos/v1/content_addressable", "sample-workspace/bazel-output/eab0d6/execroot", "sample-workspace/bazel-output/6eb7c2"),
            files(volume).filter { it.startsWith("sample-workspace/bazel-output/") }.toSet(),
        )

        // The whole volume, but two directories deep inside it
        clean(cacheTarget(volume, "all", "", 1, "bazel-nested-workspaces.sh", exclude = listOf("sample-workspace/bazel-output/eab0d6", "bazelisk")), level = 1)
        assertEquals(under("sample-workspace/bazel-output/eab0d6/execroot", "bazelisk"), files(volume))
    }

    @Test
    fun `no cleanup script deletes anything inside an excluded directory, at either level`() {
        // In each excluded directory what its script deletes elsewhere: an output base's execroot/ and action_cache/,
        // old disk cache entries, downloaded archives, a nested workspace. All old, and every limit is 1 KiB.
        val volume = volume(
            "inside-excluded",
            """
            f() { mkdir -p "${'$'}(dirname "/v/${'$'}1")"; head -c 102400 /dev/urandom > "/v/${'$'}1"; touch -d @1000000000 "/v/${'$'}1"; }
            f ob/kept/execroot/_main/out; f ob/kept/action_cache/filename_index_v0; f ob/kept/external/rules/BUILD
            f ob/other/execroot/_main/out; f ob/other/action_cache/filename_index_v0
            f dc/kept/cas/aa/entry; f dc/cas/bb/entry
            f rc/repos/v1/content_addressable/sha256/kept/file; f rc/repos/v1/content_addressable/sha256/other/file
            f nw/workspace/kept/out; f nw/workspace/other/out
            chown -R 1001:1001 /v
            chmod -R a-w /v/ob/kept/execroot /v/ob/other/execroot
            """.trimIndent(),
        )
        val targets = listOf(
            cacheTarget(volume, "output-bases", "ob", 1, "bazel-output-bases.sh", exclude = listOf("kept")),
            cacheTarget(volume, "disk-cache", "dc", 1, "bazel-disk-cache.sh", exclude = listOf("kept")),
            cacheTarget(volume, "repository-cache", "rc", 1, "bazel-repository-cache.sh", exclude = listOf("repos/v1/content_addressable/sha256/kept")),
            cacheTarget(volume, "nested", "nw", 1, "bazel-nested-workspaces.sh", exclude = listOf("workspace/kept")),
        )
        val inExcluded = files(volume).filter { "/kept/" in it }.toSet()
        assertEquals(6, inExcluded.size)

        for (level in 1..2) {
            targets.forEach { clean(it, level) }
            // Everything else is gone at level 1 already, so the scripts did run
            assertEquals(inExcluded, files(volume), "after level $level")
        }
    }

    @Test
    fun `a cleanup of a target that does not exist yet succeeds and creates nothing`() {
        val volume = volume("empty", "true")

        listOf(diskCache(volume), repositoryCache(volume), outputBases(volume), nested(volume, "n", "sample-bazel-plugin-tests")).forEach {
            clean(it, level = 1)
            clean(it, level = 2)
        }

        assertEquals(emptySet(), dirs(volume))
    }

    // --- housekeeping end to end ----------------------------------------------------------------------------------

    @Test
    fun `before a task only the targets over their limit are cleaned`() = runBlocking {
        val volume = sampleCache()
        val before = files(volume)
        val housekeeping = CacheHousekeeping(
            targets = listOf(
                nested(volume, "nested-output-bases", "bazel").copy(limitKb = 50),
                diskCache(volume, maxKb = 300),
                repositoryCache(volume, maxKb = 10_000),
                outputBases(volume, maxKb = 10_000),
            ),
            reserveKb = 0,
            probe = probe,
        )

        housekeeping.beforeTask()

        assertEquals(
            before - setOf(
                "bazel/_bazel_agent/91ce/execroot/_main/out",
                "sample-workspace/bazel-disk-cache/cas/aa/old1",
                "sample-workspace/bazel-disk-cache/cas/ab/old2",
            ),
            files(volume),
        )
    }

    @Test
    fun `a reserve the disk cannot have cleans every target at both levels and stops the run`() = runBlocking {
        val volume = sampleCache()
        val housekeeping = CacheHousekeeping(
            targets = listOf(nested(volume, "sample-bazel-plugin-tests", "sample-bazel-plugin-tests"), diskCache(volume), repositoryCache(volume), outputBases(volume)),
            reserveKb = Long.MAX_VALUE / 2,
            probe = probe,
        )

        assertFailsWith<CacheHousekeepingExhaustedException> { housekeeping.beforeTask() }

        // Only what is not a target is left
        assertEquals(setOf("sample-bazel-plugin-tests-alt/redcodes_2/out", "bazel/_bazel_agent/91ce/execroot/_main/out", "bazelisk/downloads/bazel"), files(volume))
    }

    // --- Docker's data and the helper containers ------------------------------------------------------------------

    @Test
    fun `the image cleanup removes BenchRoom's per-task images at level 1 and the agent images at level 2, nothing else`() {
        val task = tag("$prefix-dv-task")
        val agent = tag("$prefix-env-agent")

        fun imageScript(level: Int) = runScript(
            "docker-images.sh",
            "LEVEL" to "$level", "IMAGE_PREFIXES_1" to "$prefix-dv-", "IMAGE_PREFIXES_2" to "$prefix-env-", "PRUNE_UNTAGGED" to "no",
        )

        imageScript(level = 1)
        assertFalse(imageExists(task))
        assertTrue(imageExists(agent))

        imageScript(level = 2)
        assertFalse(imageExists(agent))
        assertTrue(imageExists(image), "the image both were tagged from stays")
    }

    @Test
    fun `the cleanup of Docker's data runs on the host with the level and the sizes`(@TempDir dir: Path) = runBlocking {
        val out = dir.resolve("env.txt")
        val script = dir.resolve("record.sh").also { it.writeText("echo \"${'$'}LEVEL ${'$'}SIZE_KB ${'$'}LIMIT_KB\" > '$out'\n") }

        val ok = probe.clean(CacheTarget("images", CacheTarget.Source.Docker(DockerDataKind.IMAGES), limitKb = 7, cleanupScript = script), level = 2, sizeKb = 9, limitKb = 7)

        assertTrue(ok)
        assertEquals("2 9 7", out.readText().trim())
    }

    @Test
    fun `a cleanup that hangs is killed and its helper container removed`(@TempDir dir: Path) = runBlocking {
        val volume = volume("hang", "true")
        val script = dir.resolve("hang.sh").also { it.writeText("sleep 300\n") }
        val shortProbe = DockerDiskProbe(image, cleanTimeout = 3.seconds)

        assertFailsWith<IllegalStateException> {
            shortProbe.clean(CacheTarget("hang", CacheTarget.Source.Volume(volume), limitKb = 1, cleanupScript = script), level = 1, sizeKb = 2, limitKb = 1)
        }

        assertEquals("", docker("ps", "-aq", "--filter", "volume=$volume").second.trim(), "no helper container is left on the volume")
    }

    // --- helpers --------------------------------------------------------------------------------------------------

    private fun volume(name: String, fill: String): String {
        val volume = "$prefix-$name".also { volumes.add(it) }
        val result = docker("run", "--rm", "-v", "$volume:/v", image, "sh", "-c", "set -e\n$fill")
        check(result.first == 0) { result.second }
        return volume
    }

    private fun tag(name: String): String {
        val tagged = "$name:latest".also { images.add(it) }
        check(docker("tag", image, tagged).first == 0)
        return tagged
    }

    private fun imageExists(name: String) = docker("image", "inspect", name).first == 0

    private fun runScript(script: String, vararg env: Pair<String, String>) {
        val process = ProcessBuilder("sh", cleanupDir.resolve(script).toString()).redirectErrorStream(true)
            .also { it.environment().putAll(env) }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "$script failed: $output" }
    }

    private fun docker(vararg args: String): Pair<Int, String> {
        val process = ProcessBuilder(listOf("docker") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }
}

package org.jetbrains.research.benchmark.assistant.housekeeping

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheTargetConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerDataKind
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerImageConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CacheTargetTest {

    @TempDir
    lateinit var dir: Path

    private lateinit var script: Path

    @BeforeEach
    fun createScript() {
        script = dir.resolve("clean.sh").createFile()
    }

    private fun docker(vararg mounts: MountConfig) = DockerConfig(
        image = DockerImageConfig(dockerfileDirectory = "", dockerImageTag = "image", agentExplanation = null, buildPlatform = null),
        mounts = mounts.toList(),
        postCloneScript = null,
        isDockerInDocker = false,
    )

    private val cacheVolume = MountConfig("cache", "/home/agent/.cache", createIfNotExists = false, type = MountType.VOLUME)

    private fun config(vararg targets: CacheTargetConfig, reserveGb: Double = 10.0) =
        CacheHousekeepingConfig(enabled = true, reserveGb = reserveGb, targets = targets.toList())

    private fun problems(config: CacheHousekeepingConfig, docker: DockerConfig = docker(cacheVolume)) =
        CacheTarget.problems(config, docker, dir)

    @Test
    fun `targets in one volume, a host path and Docker's data resolve with their limits in KiB`() {
        val hostDir = dir.resolve("host").createDirectories()
        val targets = CacheTarget.resolve(
            config(
                CacheTargetConfig("disk-cache", volume = "cache", subdir = "sample-workspace/bazel-disk-cache/", maxGb = 2.0, cleanup = "clean.sh"),
                CacheTargetConfig("output-bases", volume = "cache", subdir = "./sample-workspace/bazel-output", exclude = listOf("cache/"), maxGb = 1.5),
                CacheTargetConfig("host", path = hostDir.toString()),
                CacheTargetConfig("images", docker = DockerDataKind.IMAGES, maxGb = 100.0, cleanup = "clean.sh", stopWhenOver = false),
            ),
            docker(cacheVolume),
            dir,
        )

        assertEquals(listOf("disk-cache", "output-bases", "host", "images"), targets.map { it.name })
        assertEquals(CacheTarget.Source.Volume("cache"), targets[0].source)
        assertEquals("sample-workspace/bazel-disk-cache", targets[0].subdir)
        assertEquals(2L * 1024 * 1024, targets[0].limitKb)
        assertEquals(script, targets[0].cleanupScript)
        assertTrue(targets[0].cleanable)
        assertEquals("sample-workspace/bazel-output", targets[1].subdir)
        assertEquals(listOf("cache"), targets[1].exclude)
        assertEquals((1.5 * 1024 * 1024).toLong(), targets[1].limitKb)
        assertTrue(!targets[1].cleanable, "no cleanup script: measured only")
        assertEquals(CacheTarget.Source.HostPath(hostDir), targets[2].source)
        assertNull(targets[2].limitKb)
        assertEquals(CacheTarget.Source.Docker(DockerDataKind.IMAGES), targets[3].source)
        assertEquals(listOf(true, true, true, false), targets.map { it.stopWhenOver })
    }

    @Test
    fun `an excluded directory inside another one or listed twice is kept once, as the outer one`() {
        val target = CacheTarget.resolve(
            config(CacheTargetConfig("t", volume = "cache", exclude = listOf("cache/repo/candela", "cache/repo", "./cache/repo/", "cache/repository", "other"))),
            docker(cacheVolume),
            dir,
        ).single()

        // cache/repository is not inside cache/repo
        assertEquals(listOf("cache/repo", "cache/repository", "other"), target.exclude)
    }

    @Test
    fun `a target needs exactly one of volume, path and docker`() {
        val problems = problems(config(
            CacheTargetConfig("none"),
            CacheTargetConfig("two", volume = "cache", docker = DockerDataKind.IMAGES),
        ))

        assertEquals(listOf("none: needs exactly one of volume, path, docker", "two: needs exactly one of volume, path, docker"), problems)
    }

    @Test
    fun `a volume must be one of the docker json mounts, a path must exist`() {
        val problems = problems(config(
            CacheTargetConfig("v", volume = "other"),
            CacheTargetConfig("p", path = dir.resolve("missing").toString()),
        ))

        assertEquals(2, problems.size, problems.toString())
        assertEquals("target v cleans the Docker volume other, which is not one of the preset's volume mounts", problems[0])
        assertTrue(problems[1].startsWith("p: ") && problems[1].endsWith("does not exist"))
    }

    @Test
    fun `a missing path that BenchRoom creates as a bind mount is fine`() {
        val path = dir.resolve("created-by-mount").toString()
        val bind = MountConfig(path, "/x", createIfNotExists = true)

        assertEquals(emptyList(), problems(config(CacheTargetConfig("p", path = path)), docker(bind)))
    }

    @Test
    fun `a cleanup needs a limit and an existing script, a limit must not be negative`() {
        val problems = problems(config(
            CacheTargetConfig("no-limit", volume = "cache", cleanup = "clean.sh"),
            CacheTargetConfig("no-script", volume = "cache", maxGb = 1.0, cleanup = "missing.sh"),
            CacheTargetConfig("negative", volume = "cache", maxGb = -1.0),
        ))

        assertEquals(
            // The checks of the config itself come before those on the host
            listOf("no-limit: a cleanup needs max_gb", "negative: max_gb must not be negative", "no-script: cleanup script missing.sh does not exist"),
            problems,
        )
    }

    @Test
    fun `subdir and exclude are relative directories inside the volume`() {
        val problems = problems(config(
            CacheTargetConfig("abs", volume = "cache", subdir = "/abs"),
            CacheTargetConfig("up", volume = "cache", subdir = "a/../b"),
            CacheTargetConfig("sep", volume = "cache", exclude = listOf("a:b")),
            CacheTargetConfig("space", volume = "cache", exclude = listOf("a b")),
            CacheTargetConfig("glob", volume = "cache", exclude = listOf("a*")),
            // The measurement would count these as the whole directory or match them literally, the scripts would not
            CacheTargetConfig("dot", volume = "cache", exclude = listOf(".")),
            CacheTargetConfig("dot-part", volume = "cache", subdir = "a/./b"),
            CacheTargetConfig("glob-subdir", volume = "cache", subdir = "a[1]"),
            CacheTargetConfig("docker", docker = DockerDataKind.BUILD_CACHE, subdir = "x"),
        ))

        assertEquals(9, problems.size, problems.toString())
        assertTrue(problems.any { it.startsWith("abs:") })
        assertTrue(problems.any { it.startsWith("up:") })
        assertTrue(problems.any { it.startsWith("sep:") })
        assertTrue(problems.any { it.startsWith("space:") })
        assertTrue(problems.any { it.startsWith("glob:") })
        assertTrue(problems.any { it.startsWith("dot:") })
        assertTrue(problems.any { it.startsWith("dot-part:") })
        assertTrue(problems.any { it.startsWith("glob-subdir:") })
        assertTrue(problems.contains("docker: subdir and exclude are only for a volume or a path"))
    }

    @Test
    fun `names are unique and the reserve is not negative`() {
        val problems = problems(config(CacheTargetConfig("a", volume = "cache"), CacheTargetConfig("a", volume = "cache"), reserveGb = -1.0))

        assertEquals(listOf("reserve_gb must not be negative", "target name a is used more than once"), problems)
    }

    @Test
    fun `resolve lists every problem in its message`() {
        val e = assertFailsWith<IllegalArgumentException> {
            CacheTarget.resolve(config(CacheTargetConfig("v", volume = "other"), CacheTargetConfig("x")), docker(cacheVolume), dir)
        }
        assertTrue(e.message!!.startsWith("cache_housekeeping: "), e.message)
        assertTrue(e.message!!.contains("target v cleans the Docker volume other") && e.message!!.contains("x: needs exactly one"), e.message)
    }

    @Test
    fun `disabled housekeeping is not created, also with a wrong config`() {
        assertNull(CacheHousekeeping.create(CacheHousekeepingConfig(enabled = false, targets = listOf(CacheTargetConfig("x"))), docker(cacheVolume), dir))
    }
}

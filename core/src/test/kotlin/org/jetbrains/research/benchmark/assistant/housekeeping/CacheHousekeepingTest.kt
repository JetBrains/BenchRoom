package org.jetbrains.research.benchmark.assistant.housekeeping

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.parallel.Isolated
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The decisions of [CacheHousekeeping] against a [FakeDisk]; sizes in GB for readability.
 *
 * Isolated because one test changes the JVM-wide default locale, and some core test classes run concurrently.
 */
@Isolated
class CacheHousekeepingTest {

    private fun target(name: String, maxGb: Long? = null, cleanable: Boolean = true, stopWhenOver: Boolean = true) = CacheTarget(
        name = name,
        source = CacheTarget.Source.Volume("cache"),
        subdir = name,
        limitKb = maxGb?.let { it * GB },
        cleanupScript = if (cleanable && maxGb != null) Path.of("$name.sh") else null,
        stopWhenOver = stopWhenOver,
    )

    private fun housekeeping(disk: FakeDisk, reserveGb: Long, vararg targets: CacheTarget) =
        CacheHousekeeping(targets.toList(), reserveGb * GB, disk)

    @Test
    fun `targets within their limits and enough free space - nothing is cleaned`() = runTest {
        val disk = FakeDisk(freeGb = 100, "disk-cache" to 10, "output-bases" to 20)

        housekeeping(disk, 40, target("disk-cache", 40), target("output-bases", 60)).beforeTask()

        assertEquals(emptyList(), disk.cleanups)
    }

    @Test
    fun `a target over its limit is cleaned at level 1 when that is enough`() = runTest {
        val disk = FakeDisk(freeGb = 100, "disk-cache" to 50).cleaning("disk-cache", 1 to 30)

        housekeeping(disk, 40, target("disk-cache", 40)).beforeTask()

        assertEquals(listOf("disk-cache@1"), disk.cleanups)
        assertEquals(30, disk.sizeGb("disk-cache"))
    }

    @Test
    fun `a target still over its limit after level 1 is cleaned at level 2`() = runTest {
        val disk = FakeDisk(freeGb = 100, "output-bases" to 80).cleaning("output-bases", 1 to 70, 2 to 0)

        housekeeping(disk, 40, target("output-bases", 60)).beforeTask()

        assertEquals(listOf("output-bases@1", "output-bases@2"), disk.cleanups)
    }

    @Test
    fun `a target still over its limit after the last level stops the run`() = runTest {
        val disk = FakeDisk(freeGb = 100, "repository-cache" to 80).cleaning("repository-cache", 1 to 75, 2 to 70)

        val e = assertFailsWith<CacheHousekeepingExhaustedException> {
            housekeeping(disk, 40, target("repository-cache", 40)).beforeTask()
        }

        assertEquals(listOf("repository-cache@1", "repository-cache@2"), disk.cleanups)
        assertContains(e.message.orEmpty(), "repository-cache is 70.0 GB after cleanup level 2, its limit is 40.0 GB")
    }

    @Test
    fun `a target that does not stop the run stays over its limit after the last level and the next target is still cleaned`() = runTest {
        // Base images that the cleanup never removes keep Docker's images over the limit
        val disk = FakeDisk(freeGb = 100, "docker-images" to 70, "disk-cache" to 50)
            .cleaning("docker-images", 1 to 68, 2 to 65).cleaning("disk-cache", 1 to 30)

        housekeeping(disk, 40, target("docker-images", 50, stopWhenOver = false), target("disk-cache", 40)).beforeTask()

        assertEquals(listOf("docker-images@1", "docker-images@2", "disk-cache@1"), disk.cleanups)
    }

    @Test
    fun `a target that does not stop the run still leaves the reserve to stop it`() = runTest {
        val disk = FakeDisk(freeGb = 10, "docker-images" to 70).cleaning("docker-images", 1 to 68, 2 to 65)

        val e = assertFailsWith<CacheHousekeepingExhaustedException> {
            housekeeping(disk, 40, target("docker-images", 50, stopWhenOver = false)).beforeTask()
        }

        assertContains(e.message.orEmpty(), "the reserve is 40.0 GB")
    }

    @Test
    fun `each target is kept within its own limit`() = runTest {
        val disk = FakeDisk(freeGb = 100, "disk-cache" to 50, "output-bases" to 10, "repository-cache" to 45)
            .cleaning("disk-cache", 1 to 30).cleaning("repository-cache", 1 to 20)

        housekeeping(disk, 40, target("disk-cache", 40), target("output-bases", 60), target("repository-cache", 40)).beforeTask()

        assertEquals(listOf("disk-cache@1", "repository-cache@1"), disk.cleanups)
    }

    @Test
    fun `a measured-only target over its limit and a missing target are not cleaned`() = runTest {
        val disk = FakeDisk(freeGb = 100, "cache-volume" to 250, "nested" to null)

        housekeeping(disk, 40, target("cache-volume", 200, cleanable = false), target("nested", 1)).beforeTask()

        assertEquals(emptyList(), disk.cleanups)
    }

    @Test
    fun `under the reserve every target is cleaned cheapest first until the reserve is free`() = runTest {
        // All within their limits; the first two together free enough
        val disk = FakeDisk(freeGb = 30, "scratch" to 1, "output-bases" to 50, "disk-cache" to 35)
            .cleaning("scratch", 1 to 0).cleaning("output-bases", 1 to 35).cleaning("disk-cache", 1 to 20)

        housekeeping(disk, 40, target("scratch", 1), target("output-bases", 60), target("disk-cache", 40)).beforeTask()

        assertEquals(listOf("scratch@1", "output-bases@1"), disk.cleanups)
        assertEquals(46, disk.freeGb)
    }

    @Test
    fun `under the reserve level 2 follows when level 1 of every target is not enough`() = runTest {
        val disk = FakeDisk(freeGb = 10, "output-bases" to 50, "disk-cache" to 35)
            .cleaning("output-bases", 1 to 45, 2 to 0).cleaning("disk-cache", 1 to 30, 2 to 0)

        housekeeping(disk, 40, target("output-bases", 60), target("disk-cache", 40)).beforeTask()

        assertEquals(listOf("output-bases@1", "disk-cache@1", "output-bases@2"), disk.cleanups)
        assertEquals(65, disk.freeGb)
    }

    @Test
    fun `an empty or missing target is skipped while freeing the reserve`() = runTest {
        val disk = FakeDisk(freeGb = 10, "scratch" to 0, "gone" to null, "disk-cache" to 35).cleaning("disk-cache", 1 to 0)

        housekeeping(disk, 40, target("scratch", 1), target("gone", 1), target("disk-cache", 40)).beforeTask()

        assertEquals(listOf("disk-cache@1"), disk.cleanups)
    }

    @Test
    fun `a reserve that cleaning everything cannot free stops the run`() = runTest {
        // Something outside the targets fills the disk
        val disk = FakeDisk(freeGb = 5, "disk-cache" to 10).cleaning("disk-cache", 1 to 8, 2 to 0)

        val e = assertFailsWith<CacheHousekeepingExhaustedException> {
            housekeeping(disk, 40, target("disk-cache", 40)).beforeTask()
        }

        assertEquals(listOf("disk-cache@1", "disk-cache@2"), disk.cleanups)
        assertContains(e.message.orEmpty(), "15.0 GB free after cleaning everything, the reserve is 40.0 GB")
    }

    @Test
    fun `sizes in the messages have a decimal point whatever the machine's locale`() = runTest {
        val disk = FakeDisk(freeGb = 5, "disk-cache" to 10).cleaning("disk-cache", 1 to 8, 2 to 0)

        val e = withFormatLocale(Locale.GERMANY) {
            assertFailsWith<CacheHousekeepingExhaustedException> { housekeeping(disk, 40, target("disk-cache", 40)).beforeTask() }
        }

        assertContains(
            e.message.orEmpty(),
            "15.0 GB free",
            message = "CacheHousekeeping must format sizes with Locale.ROOT: the default locale writes a decimal comma on machines set to e.g. Germany",
        )
    }

    @Test
    fun `cleaning a target over its limit that frees the reserve needs no second round`() = runTest {
        val disk = FakeDisk(freeGb = 30, "disk-cache" to 50, "output-bases" to 20).cleaning("disk-cache", 1 to 30)

        housekeeping(disk, 40, target("disk-cache", 40), target("output-bases", 60)).beforeTask()

        assertEquals(listOf("disk-cache@1"), disk.cleanups)
    }

    @Test
    fun `a failed measurement skips the housekeeping for this task`() = runTest {
        val disk = FakeDisk(freeGb = 1, "disk-cache" to 50).apply { measureFails = true }

        housekeeping(disk, 40, target("disk-cache", 40)).beforeTask()

        assertEquals(emptyList(), disk.cleanups)
    }

    @Test
    fun `a failed cleanup is logged and the next level runs`() = runTest {
        val disk = FakeDisk(freeGb = 100, "disk-cache" to 50).cleaning("disk-cache", 2 to 0).apply { failingLevels += 1 }

        housekeeping(disk, 40, target("disk-cache", 40)).beforeTask()

        assertEquals(listOf("disk-cache@1", "disk-cache@2"), disk.cleanups)
        assertEquals(0, disk.sizeGb("disk-cache"))
    }

    @Test
    fun `the housekeeping runs again before every task`() = runTest {
        val disk = FakeDisk(freeGb = 100, "disk-cache" to 50).cleaning("disk-cache", 1 to 30)
        val housekeeping = housekeeping(disk, 40, target("disk-cache", 40))

        housekeeping.beforeTask()
        disk.grow("disk-cache", 15)
        housekeeping.beforeTask()

        assertEquals(listOf("disk-cache@1", "disk-cache@1"), disk.cleanups)
    }

    private inline fun <T> withFormatLocale(locale: Locale, block: () -> T): T {
        val previous = Locale.getDefault(Locale.Category.FORMAT)
        Locale.setDefault(Locale.Category.FORMAT, locale)
        try {
            return block()
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous)
        }
    }

    private companion object {
        const val GB = 1024L * 1024L
    }

    /** Sizes and free space in KiB; a cleanup sets the size its [cleaning] rule gives and frees the difference. */
    private class FakeDisk(freeGb: Long, vararg sizesGb: Pair<String, Long?>) : DiskProbe {
        private var freeKb = freeGb * GB
        private val sizes = sizesGb.associate { (name, gb) -> name to gb?.let { it * GB } }.toMutableMap()
        private val rules = mutableMapOf<Pair<String, Int>, Long>()
        val cleanups = mutableListOf<String>()
        val failingLevels = mutableSetOf<Int>()
        var measureFails = false

        val freeGb: Long get() = freeKb / GB

        fun sizeGb(name: String) = sizes[name]?.let { it / GB }

        fun cleaning(name: String, vararg levelToGb: Pair<Int, Long>) = apply {
            levelToGb.forEach { (level, gb) -> rules[name to level] = gb * GB }
        }

        fun grow(name: String, gb: Long) {
            sizes[name] = sizes.getValue(name)!! + gb * GB
            freeKb -= gb * GB
        }

        override suspend fun measure(targets: List<CacheTarget>): DiskMeasurement {
            if (measureFails) error("docker is not answering")
            return DiskMeasurement(targets.associate { it.name to sizes[it.name] }, freeKb)
        }

        override suspend fun clean(target: CacheTarget, level: Int, sizeKb: Long, limitKb: Long): Boolean {
            cleanups += "${target.name}@$level"
            if (level in failingLevels) return false
            val after = rules[target.name to level] ?: return true
            freeKb += sizes.getValue(target.name)!! - after
            sizes[target.name] = after
            return true
        }
    }
}

package org.jetbrains.research.benchmark.assistant.housekeeping

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.CancellationException
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import java.nio.file.Path
import java.util.Locale

/** The disk cannot be kept within the housekeeping limits; the run stops instead of filling it. */
class CacheHousekeepingExhaustedException(reason: String) : IllegalStateException("Cache housekeeping: $reason, the run stops")

/**
 * Keeps the caches of the validation stage within their limits. [beforeTask] runs between two tasks, while no task
 * container runs, so every cache is unused:
 * - every target is measured and the sizes are logged;
 * - a target over its limit is cleaned, level by level up to [MAX_LEVEL], until it is within its limit;
 * - if less than [reserveKb] is free, every cleanable target is cleaned in the configured order (cheapest to rebuild
 *   first), level by level, until the reserve is free again.
 * A target that stays over its limit after the last level (unless its `stopWhenOver` is false: then it is logged),
 * or a reserve that cleaning cannot free, throws [CacheHousekeepingExhaustedException]. A measurement or cleanup that fails (Docker error, timeout) is logged and
 * skipped: the next task goes on, and the check before the one after measures again.
 *
 * One pipeline process runs one task at a time; a second process on the same Docker host is not seen here.
 */
class CacheHousekeeping(
    private val targets: List<CacheTarget>,
    private val reserveKb: Long,
    private val probe: DiskProbe,
) {
    // Measured-only targets are reported when they go over their limit, not before every task
    private val overMeasuredOnly = mutableSetOf<String>()

    init {
        logger.info {
            "Cache housekeeping: ${reserveKb.gb} GB reserve; " + targets.joinToString("; ") { target ->
                val limit = target.limitKb?.let { "max ${it.gb} GB" } ?: "no limit"
                "${target.name} $limit${if (target.cleanable) ", cleanup ${target.cleanupScript!!.fileName}" else ", measured only"}"
            }
        }
    }

    suspend fun beforeTask() {
        val measurement = measure(targets) ?: return
        logger.info {
            "Cache housekeeping: ${measurement.freeKb.gb} GB free; " +
                targets.joinToString("; ") { "${it.name} ${measurement.sizesKb[it.name]?.let { kb -> "${kb.gb} GB" } ?: "missing"}" }
        }
        reportMeasuredOnly(measurement)
        val over = targets.filter { it.isOver(measurement.sizesKb[it.name]) }
        for (target in over) enforceLimit(target, measurement.sizesKb[target.name]!!)
        val free = if (over.isEmpty()) measurement.freeKb else measure(emptyList())?.freeKb ?: return
        if (free < reserveKb) keepReserve(free)
    }

    // Cleans [target] level by level until it is within its limit
    private suspend fun enforceLimit(target: CacheTarget, sizeKb: Long) {
        val limit = target.limitKb!!
        var size = sizeKb
        for (level in 1..MAX_LEVEL) {
            logger.info { "Cache housekeeping: ${target.name} is ${size.gb} GB, over its ${limit.gb} GB: cleanup level $level" }
            clean(target, level, size)
            val before = size
            // A failed measurement skips the rest; a target the cleanup removed altogether is empty
            size = (measure(listOf(target)) ?: return).sizesKb[target.name] ?: 0
            logger.info {
                "Cache housekeeping: ${target.name} is ${size.gb} GB after cleanup level $level (was ${before.gb} GB)" +
                    if (size <= limit) ", within its ${limit.gb} GB" else ", still over its ${limit.gb} GB"
            }
            if (size <= limit) return
        }
        if (!target.stopWhenOver) {
            logger.warning { "Cache housekeeping: ${target.name} is ${size.gb} GB after cleanup level $MAX_LEVEL, over its ${limit.gb} GB; the run goes on (stop_when_over is false)" }
            return
        }
        throw CacheHousekeepingExhaustedException("${target.name} is ${size.gb} GB after cleanup level $MAX_LEVEL, its limit is ${limit.gb} GB")
    }

    // Cleans every target, cheapest first and level by level, until the reserve is free
    private suspend fun keepReserve(freeKb: Long) {
        val cleanable = targets.filter { it.cleanable }
        logger.info { "Cache housekeeping: ${freeKb.gb} GB free, under the ${reserveKb.gb} GB reserve: cleaning ${cleanable.joinToString { it.name }}" }
        var free = freeKb
        for (level in 1..MAX_LEVEL) {
            for (target in cleanable) {
                val size = measure(listOf(target))?.sizesKb?.get(target.name) ?: continue
                if (size == 0L) continue
                clean(target, level, size)
                free = measure(emptyList())?.freeKb ?: return
                logger.info { "Cache housekeeping: ${free.gb} GB free after cleanup level $level of ${target.name}" }
                if (free >= reserveKb) return
            }
        }
        throw CacheHousekeepingExhaustedException("${free.gb} GB free after cleaning everything, the reserve is ${reserveKb.gb} GB")
    }

    private fun CacheTarget.isOver(sizeKb: Long?): Boolean = cleanable && sizeKb != null && sizeKb > limitKb!!

    private suspend fun measure(targets: List<CacheTarget>): DiskMeasurement? = try {
        probe.measure(targets)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.warning { "Cache housekeeping: measuring ${targets.joinToString { it.name }.ifEmpty { "the free space" }} failed, skipped: ${e.message}" }
        null
    }

    // A failed cleanup is not retried at once: the measurement after it decides whether to go to the next level.
    private suspend fun clean(target: CacheTarget, level: Int, sizeKb: Long) {
        try {
            if (!probe.clean(target, level, sizeKb, target.limitKb!!)) logger.warning { "Cache housekeeping: cleanup of ${target.name} at level $level failed" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warning { "Cache housekeeping: cleanup of ${target.name} at level $level failed: ${e.message}" }
        }
    }

    private fun reportMeasuredOnly(measurement: DiskMeasurement) {
        for (target in targets.filter { !it.cleanable && it.limitKb != null }) {
            val size = measurement.sizesKb[target.name] ?: continue
            if (size > target.limitKb!!) {
                if (overMeasuredOnly.add(target.name)) logger.warning { "Cache housekeeping: ${target.name} is ${size.gb} GB, over its ${target.limitKb.gb} GB (measured only, not cleaned)" }
            } else if (overMeasuredOnly.remove(target.name)) {
                logger.info { "Cache housekeeping: ${target.name} is ${size.gb} GB, within its ${target.limitKb.gb} GB again" }
            }
        }
    }

    private val Long.gb: String get() = "%.1f".format(Locale.ROOT, this / (1024.0 * 1024.0))

    companion object {
        const val MAX_LEVEL = 2

        private val logger = LoggerFactory.create(CacheHousekeeping::class)

        /** The housekeeping of [config]; null if it is disabled. @throws IllegalArgumentException for a wrong config. */
        fun create(config: CacheHousekeepingConfig, docker: DockerConfig, baseDir: Path): CacheHousekeeping? {
            if (!config.enabled) return null
            return CacheHousekeeping(
                targets = CacheTarget.resolve(config, docker, baseDir),
                reserveKb = (config.reserveGb * 1024 * 1024).toLong(),
                probe = DockerDiskProbe(config.helperImage),
            )
        }
    }
}

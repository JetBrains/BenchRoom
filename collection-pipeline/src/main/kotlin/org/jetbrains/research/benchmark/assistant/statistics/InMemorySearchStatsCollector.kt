package org.jetbrains.research.benchmark.assistant.statistics

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class InMemorySearchStatsCollector : SearchStatsCollector {
    private val stages = ConcurrentHashMap<String, StageCounters>()

    override suspend fun recordStageRun(
        stageId: String,
        succeeded: Boolean,
        itemsProduced: Int,
        elapsedMs: Long,
        failure: Throwable?,
    ) {
        val counters = stages.computeIfAbsent(stageId) { StageCounters() }
        counters.runs.incrementAndGet()
        counters.totalElapsedMs.addAndGet(elapsedMs)
        if (succeeded) {
            counters.succeeded.incrementAndGet()
            counters.itemsProduced.addAndGet(itemsProduced)
        } else {
            counters.failed.incrementAndGet()
            val reason = failure?.let { it::class.simpleName } ?: "Unknown"
            counters.failureReasons.computeIfAbsent(reason) { AtomicInteger() }.incrementAndGet()
        }
    }

    override fun recordFilterDecision(stageId: String, filterId: String, itemId: String, accepted: Boolean) {
        val stage = stages.computeIfAbsent(stageId) { StageCounters() }
        val filter = stage.filters.computeIfAbsent(filterId) { FilterIdLists() }
        if (accepted) filter.accepted.add(itemId) else filter.rejected.add(itemId)
    }

    override fun snapshot(): SearchStatistics {
        val stageSnapshot = stages.mapValues { (_, c) ->
            StageStatistics(
                runs = c.runs.get(),
                succeeded = c.succeeded.get(),
                failed = c.failed.get(),
                itemsProduced = c.itemsProduced.get(),
                totalElapsedMs = c.totalElapsedMs.get(),
                failureReasons = c.failureReasons.mapValues { it.value.get() },
                filters = c.filters.mapValues { (_, fc) ->
                    val acceptedItems = fc.accepted.toList()
                    val rejectedItems = fc.rejected.toList()
                    FilterStatistics(
                        accepted = acceptedItems.size,
                        rejected = rejectedItems.size,
                        acceptedItems = acceptedItems,
                        rejectedItems = rejectedItems,
                    )
                },
            )
        }
        return SearchStatistics(stages = stageSnapshot)
    }

    private class StageCounters {
        val runs = AtomicInteger()
        val succeeded = AtomicInteger()
        val failed = AtomicInteger()
        val itemsProduced = AtomicInteger()
        val totalElapsedMs = AtomicLong()
        val failureReasons = ConcurrentHashMap<String, AtomicInteger>()
        val filters = ConcurrentHashMap<String, FilterIdLists>()
    }

    private class FilterIdLists {
        val accepted = ConcurrentLinkedQueue<String>()
        val rejected = ConcurrentLinkedQueue<String>()
    }
}

package org.jetbrains.research.benchmark.assistant.util

import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequest
import java.util.concurrent.atomic.AtomicInteger

/**
 * Utility class for tracking and displaying progress of a specific task or operation.
 *
 * @property subject Description or name of the task being tracked.
 * @constructor Initializes a new instance of the class with the provided task description.
 */
internal class ProgressUtils<T>(
    val subject: String,
) {
    private val lock = Any()
    private val counter = AtomicInteger()
    private val detected = AtomicInteger()

    fun incrementCounter() = counter.incrementAndGet()
    fun incrementDetected() = detected.incrementAndGet()
    fun printProgress() = printProgress(null)

    fun printProgress(size: Int?) {
        val cyan = "\u001B[36m"
        val red = "\u001B[31m"
        val yellow = "\u001B[33m"
        val reset = "\u001B[0m"
        synchronized(lock) {
            print("\r\uD83D\uDD0D $subject searched: ${cyan}${counter.get()}${reset}, detected: ${yellow}${detected.get()}${reset} ${size?.let { "| Remaining: ${red}${it-counter.get()}${reset}" } ?: ""}")
            System.out.flush()
        }
    }

    fun finished() {
        synchronized(lock) {
            println()
        }
    }

    /** The result at the moment the search hit its target, with [stillRunning] items left to bonus mode. */
    fun earlyFinished(accepted: List<T>, stillRunning: Int) {
        val starStruck = "🤩"
        synchronized(lock) {
            println()
            println("Initial result of searching for $subject. Found ${accepted.size} valid items:")
            printItems(accepted)
            println(
                "$starStruck $stillRunning more $subject still being checked, " +
                    "you might get some bonus search items at the end of search"
            )
        }
    }

    fun finished(accepted: List<T>) {
        synchronized(lock) {
            println()
            println("Final result of searching for $subject. Found ${accepted.size} valid items:")
            printItems(accepted)
        }
    }

    private fun printItems(items: List<T>) {
        for (item in items) {
            if (item is Repository) {
                println(" - ${item.url}: ${item.description}")
            } else if (item is Pair<*, *> && item.first is GitHubPullRequest) {
                val pr = item.first as GitHubPullRequest
                println(" - ${pr.number}: ${pr.title}")
            }
        }
    }
}
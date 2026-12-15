package org.jetbrains.research.benchmark.assistant.util

val FULL_COMMIT_HASH = Regex("[0-9a-f]{40}")

/** Lower case only: callers lowercase the candidate first. Seven is git's shortest default abbreviation. */
val ABBREVIATED_COMMIT_HASH = Regex("[0-9a-f]{7,40}")

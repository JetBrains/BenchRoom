package org.jetbrains.research.benchmark.assistant.vcs.common

import kotlin.time.Instant

data class Comment(
    val body: String,
    val updatedAt: Instant
)

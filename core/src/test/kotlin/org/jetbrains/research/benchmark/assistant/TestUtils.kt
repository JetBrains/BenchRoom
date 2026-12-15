package org.jetbrains.research.benchmark.assistant

import kotlin.time.Duration.Companion.minutes

internal val DOCKER_TEST_TIMEOUT = 10.minutes

enum class IssueSystemId { YOUTRACK, GITHUB }
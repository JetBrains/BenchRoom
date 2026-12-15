package org.jetbrains.research.benchmark.assistant.vcs.exceptions

import kotlin.time.Instant

internal class NotFoundException(message: String) : Exception(message)

internal class GraphQLNotSupportedException(message: String) : Exception(message)

class RateLimitExceededException(val retryAt: Instant) : RuntimeException("Rate limit exceeded. Retry at: $retryAt")

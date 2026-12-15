package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

/** A window over a result set. Always explicit at the call site, so no query fetches everything by accident. */
data class Page(val limit: Int?, val offset: Int = 0) {
    companion object {
        const val DEFAULT_LIMIT = 100
        const val MAX_LIMIT = 500

        /** Every row. No endpoint may serve this; it exists for callers that are not answering a request. */
        val UNBOUNDED = Page(limit = null)

        fun of(limit: Int?, offset: Int?) = Page(
            limit = (limit ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT),
            offset = offset ?: 0,
        )
    }
}

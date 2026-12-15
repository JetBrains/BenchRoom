package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubRateLimitResponse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RateLimitTest {

    @Test
    @Tag("external")
    fun `getRateLimitStatus returns valid response from GitHub API`() = runTest {
        val response = getRateLimitStatus()
        println("Rate Limit Status:")
        println("  Core API: ${response.resources.core.remaining}/${response.resources.core.limit}, retryInstant: ${response.resources.core.retryInstant}")
        println("  Search API: ${response.resources.search.remaining}/${response.resources.search.limit}, retryInstant: ${response.resources.search.retryInstant}")
        println("  GraphQL API: ${response.resources.graphql.remaining}/${response.resources.graphql.limit}, retryInstant: ${response.resources.graphql.retryInstant}")
        println("  Retry Time: ${response.resources.getRetryTime()}")
    }
    @Test
    fun `getRetryTime returns reset time when one rate limit is exhausted`() {
        val coreResetTime = 2L
        val searchResetTime = 3L
        val graphqlResetTime = 4L

        val resources = GitHubRateLimitResponse.Resources(
            core = GitHubRateLimitResponse.Info(limit = 5000, remaining = 0, reset = coreResetTime),
            search = GitHubRateLimitResponse.Info(limit = 30, remaining = 30, reset = searchResetTime),
            graphql = GitHubRateLimitResponse.Info(limit = 5000, remaining = 5000, reset = graphqlResetTime)
        )

        val retryTime = resources.getRetryTime()

        assertEquals(Instant.fromEpochSeconds(coreResetTime), retryTime)
    }

    @Test
    fun `getRetryTime returns latest reset time when multiple rate limits are exhausted`() {
        val coreResetTime = 2L
        val searchResetTime = 5L
        val graphqlResetTime = 3L
        val resources = GitHubRateLimitResponse.Resources(
            core = GitHubRateLimitResponse.Info(limit = 5000, remaining = 0, reset = coreResetTime),
            search = GitHubRateLimitResponse.Info(limit = 30, remaining = 0, reset = searchResetTime),
            graphql = GitHubRateLimitResponse.Info(limit = 5000, remaining = 0, reset = graphqlResetTime)
        )
        val retryTime = resources.getRetryTime()

        assertEquals(
            Instant.fromEpochSeconds(searchResetTime),
            retryTime,
            "Should return the latest reset time (search)"
        )
    }
}

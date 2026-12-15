package org.jetbrains.research.benchmark.assistant.vcs

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import kotlin.time.Duration.Companion.milliseconds

internal const val defaultRequestTimeoutMillis: Long = 60_000
internal const val defaultConnectTimeoutMillis: Long = 30_000
internal const val defaultSocketTimeoutMillis: Long = 60_000

internal const val defaultRetryDelay: Long = 500L
internal const val defaultMaxRetries: Int = 3

private val logger = LoggerFactory.createFileLogger()

/**
 * Performs an HTTP GET request with retry capabilities.
 *
 * This function attempts multiple HTTP GET requests to a specified URL using the provided HttpClient.
 * In case of failures, the function retries the request up to a maximum number of attempts with a delay between retries.
 *
 * @param requestType the function to make the HTTP request, which takes a URL and a block for configuring the request.
 * @param url the URL to which the GET request should be sent.
 * @param acceptHeader the value to set for the "Accept" header in the HTTP request.
 * @param authRequired indicates whether authentication is required; if true, an Authorization header will be added.
 * @param maxAttempts the maximum number of attempts to perform the HTTP request before failing. Defaults to 3 attempts.
 * @return the response body as a String if the request is successful.
 * @throws Exception if all attempts fail or an unexpected error occurs during the request process.
 */
suspend fun performHttpRequestWithRetry(
    requestType: suspend (url: String, block: HttpRequestBuilder.() -> Unit) -> HttpResponse,
    url: String,
    acceptHeader: String,
    authRequired: Boolean,
    token: String? = null,
    maxAttempts: Int = defaultMaxRetries,
): HttpResponse {
    var lastError: Exception? = null
    for (attempt in 1..maxAttempts) {
        try {
            return requestType(url) {
                if (authRequired) {
                    header("Authorization", "Bearer $token")
                }
                header("Accept", acceptHeader)
                timeout {
                    requestTimeoutMillis = defaultRequestTimeoutMillis
                    connectTimeoutMillis = defaultConnectTimeoutMillis
                    socketTimeoutMillis = defaultSocketTimeoutMillis
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug { "Attempt #$attempt failed: ${e.message}" }
            lastError = e
            delay((defaultRetryDelay * attempt).milliseconds)
        }
    }
    throw lastError ?: RuntimeException("Unknown error when calling $url")
}

private const val MAX_REJECTION_BODY_CHARS = 300

/** Throws [CredentialRejectedException], prefixed with [rejection], when the service answered 401 Unauthorized. */
internal suspend fun HttpResponse.checkAuthorization(rejection: String) {
    if (status != HttpStatusCode.Unauthorized) return
    throw CredentialRejectedException("$rejection ($status: ${bodyAsText().take(MAX_REJECTION_BODY_CHARS)})")
}

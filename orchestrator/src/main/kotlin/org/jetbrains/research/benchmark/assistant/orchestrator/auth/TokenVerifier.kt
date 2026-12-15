package org.jetbrains.research.benchmark.assistant.orchestrator.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

fun interface TokenVerifier {
    /** Returns the verified caller email, or null if the token is invalid. */
    suspend fun verify(accessToken: String): String?
}

/**
 * Verifies a Google access token with Google's public userinfo endpoint. This establishes identity only; an application
 * must separately decide whether that identity is authorized to use its services.
 */
class GoogleTokenVerifier(
    private val cacheTtl: Duration = 5.minutes,
) : TokenVerifier {

    private val logger = LoggerFactory.getLogger(GoogleTokenVerifier::class.java)

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }

    private class CacheEntry(val email: String, val expiresAtMillis: Long)

    // Keyed by token hash, not the token itself, so raw credentials never sit in the heap
    // longer than a request. Verification results are cached because the frontend calls the
    // API on every interaction and asking Google each time would add latency and rate-limit risk.
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    override suspend fun verify(accessToken: String): String? {
        val key = sha256(accessToken)
        val now = System.currentTimeMillis()
        cache[key]?.let { entry ->
            if (entry.expiresAtMillis > now) return entry.email
            cache.remove(key)
        }

        val response = httpClient.get(USERINFO_URL) {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }
        if (!response.status.isSuccess()) {
            logger.warn("Google rejected an access token: status=${response.status}")
            return null
        }
        val info = response.body<GoogleUserInfo>()
        if (info.email.isNullOrBlank() || info.verifiedEmail != true) {
            logger.warn("Google access token resolved to an unusable identity: email present=${!info.email.isNullOrBlank()}, verified=${info.verifiedEmail}")
            return null
        }

        if (cache.size > MAX_CACHE_SIZE) {
            cache.entries.removeIf { it.value.expiresAtMillis <= now }
        }
        cache[key] = CacheEntry(info.email, now + cacheTtl.inWholeMilliseconds)
        return info.email
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val USERINFO_URL = "https://www.googleapis.com/oauth2/v2/userinfo"
        private const val MAX_CACHE_SIZE = 1000
    }
}

@Serializable
private data class GoogleUserInfo(
    val email: String? = null,
    @SerialName("verified_email") val verifiedEmail: Boolean? = null,
)

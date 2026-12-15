package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.toMap
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.research.benchmark.assistant.util.getGitHubToken
import org.jetbrains.research.benchmark.assistant.vcs.checkAuthorization
import org.jetbrains.research.benchmark.assistant.vcs.performHttpRequestWithRetry
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubNotFoundErrorResponse

internal const val GITHUB_TOKEN_REJECTED = "GitHub rejected the GitHub token (GITHUB_TOKEN)"

// GraphQL requests
internal suspend inline fun <reified T> graphqlRequest(query: String): T {
    val client = HttpClient(CIO) {
        install(ContentNegotiation) {
            json()
        }
    }
    val response: HttpResponse = client.use {
        client.post("https://api.github.com/graphql") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${getGitHubToken()}")
            setBody(JsonObject(mapOf("query" to JsonPrimitive(query))))
            timeout {
                requestTimeoutMillis = 60_000
                connectTimeoutMillis = 30_000
                socketTimeoutMillis = 60_000
            }
        }
    }
    response.checkAuthorization(GITHUB_TOKEN_REJECTED)
    response.checkRateLimits()
    response.checkInvalidCursor()
    response.checkGraphQlErrors()

    return Json.decodeFromString(response.bodyAsText())
}

// REST requests
/**
 * Represents different GitHub host configurations for accessing various
 * parts of the GitHub API or raw content.
 *
 * @property baseUrl The base URL for the specified host configuration.
 * @property defaultAcceptHeader The default value for the "Accept" HTTP header
 * used when making requests to this host.
 * @property authRequired Indicates whether authentication is required
 * to access resources on this host.
 */
internal enum class GitHubHost(
    val baseUrl: String,
    val defaultAcceptHeader: String,
    val authRequired: Boolean = true
) {
    DIFF(
        baseUrl = "https://api.github.com/repos",
        defaultAcceptHeader = "application/vnd.github.v3.diff",
        authRequired = true
    ),
    HTML(
        baseUrl = "https://github.com",
        defaultAcceptHeader = "text/html",
        authRequired = false
    ),
    RAW(
        baseUrl = "https://raw.githubusercontent.com",
        defaultAcceptHeader = "application/vnd.github.v3.raw",
        authRequired = false
    ),
    JSON(
        baseUrl = "https://api.github.com/repos",
        defaultAcceptHeader = "application/json",
        authRequired = true
    ),
    SEARCH(
        baseUrl = "https://api.github.com/search",
        defaultAcceptHeader = "application/vnd.github.cloak-preview+json",
        authRequired = true
    ) {
      // In this case, repo and owner constraints are being created inside query, represented by path
      override fun buildUrl(owner: String, repo: String, path: String): String {
          return "$baseUrl/$path"
      }
    } ;


    open fun buildUrl(owner: String, repo: String, path: String): String {
        return "$baseUrl/$owner/$repo/$path"
    }
}

/**
 * Fetches non-JSON content from a GitHub repository using the specified host configuration.
 *
 * @param owner the owner of the GitHub repository.
 * @param repo the name of the repository.
 * @param path the file path within the repository to fetch content from.
 * @param host the GitHub host configuration to use (e.g., API, RAW).
 * @return the content of the specified file or resource as an `Any` type.
 */
internal suspend inline fun <reified T> fetchNonJsonFromGitHub(
    owner: String,
    repo: String,
    path: String,
    host: GitHubHost,
    token: String = getGitHubToken(),
): T {
    val client = HttpClient()
    client.use {
        val response = performHttpRequestWithRetry(
            requestType = client::get,
            url = host.buildUrl(owner, repo, path),
            acceptHeader = host.defaultAcceptHeader,
            authRequired = host.authRequired,
            token = token
        )
        if (host.authRequired) response.checkAuthorization(GITHUB_TOKEN_REJECTED)
        response.checkRateLimits()

        return response.bodyAsText() as T
    }
}

/**
 * Fetches and decodes JSON content from a specified GitHub repository path into a Kotlin object of type T.
 *
 * @param T the type of the object to decode the JSON content into.
 * @param owner the owner of the GitHub repository.
 * @param repo the name of the GitHub repository.
 * @param path the path of the file within the repository to fetch JSON content from.
 * @param token the GitHub authentication token.
 * @return an object of type T if the JSON content is successfully fetched and decoded, or null if the content is blank.
 */
internal suspend inline fun <reified T : Any> fetchJsonFromGitHub(
    owner: String,
    repo: String,
    path: String,
    token: String = getGitHubToken(),
): T? {
    val json = Json { ignoreUnknownKeys = true }
    val client = HttpClient()
    val host = GitHubHost.JSON
    client.use {
        val response = performHttpRequestWithRetry(
            requestType = client::get,
            url = host.buildUrl(owner, repo, path),
            acceptHeader = host.defaultAcceptHeader,
            authRequired = host.authRequired,
            token = token,
        )
        response.checkAuthorization(GITHUB_TOKEN_REJECTED)
        response.checkRateLimits()

        try {
            return json.decodeFromString(response.bodyAsText())
        } catch (_: SerializationException) {
            // The Json endpoint will give this format of response if something is not found.
            // If there is another problem, this should throw again.
            json.decodeFromString<GitHubNotFoundErrorResponse>(response.bodyAsText())
            return null
        }
    }
}

internal suspend inline fun <reified T : Any> fetchSearchFromGitHub(
    owner: String,
    repo: String,
    path: String,
    token: String,
): T {
    val json = Json { ignoreUnknownKeys = true }
    val client = HttpClient()
    val host = GitHubHost.SEARCH
    client.use {
        val response = performHttpRequestWithRetry(
            requestType = client::get,
            url = host.buildUrl(owner, repo, path),
            acceptHeader = host.defaultAcceptHeader,
            authRequired = host.authRequired,
            token = token,
        )
        response.checkAuthorization(GITHUB_TOKEN_REJECTED)
        response.checkRateLimits()

        return json.decodeFromString<T>(response.bodyAsText())
    }
}

internal suspend fun fetchHeadersFromGitHub(
    owner: String,
    repo: String,
    path: String,
    host: GitHubHost,
): Map<String, List<String>> {
    val client = HttpClient()
    client.use {
        val response =  performHttpRequestWithRetry(
            requestType = client::head,
            url = host.buildUrl(owner, repo, path),
            acceptHeader = host.defaultAcceptHeader,
            authRequired = host.authRequired,
        )

        response.checkRateLimits()

        return response.headers.toMap()
    }
}

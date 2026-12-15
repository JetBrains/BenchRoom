package org.jetbrains.research.benchmark.assistant.orchestrator.service

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpRunTokenVerifierTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun verifier(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpRunTokenVerifier(
            HttpClient(MockEngine { request ->
                requests += request
                handler(request)
            })
        )

    private fun MockRequestHandleScope.respondJson(content: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(content, status, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))

    @Test
    fun `a LiteLLM key is sent as a bearer token to the configured base URL`() = runTest {
        val verifier = verifier { respondJson("""{"object":"list","data":[]}""") }

        val reason = verifier.verify(
            RunToken.Llm,
            RunEnvParameters(litellmToken = SecretToken("sk-lite"), litellmBaseUrl = "https://litellm.test/"),
        )

        assertNull(reason)
        val request = requests.single()
        assertEquals("https://litellm.test/v1/models", request.url.toString())
        assertEquals("Bearer sk-lite", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `a LiteLLM check without a base URL fails without contacting a server`() = runTest {
        val verifier = verifier { respondJson("""{"object":"list","data":[]}""") }

        val reason = verifier.verify(RunToken.Llm, RunEnvParameters(litellmToken = SecretToken("sk-lite")))

        assertEquals("LiteLLM base URL is required", reason)
        assertEquals(0, requests.size)
    }

    // The other tests hand the verifier a client they built, so this one runs the default CIO client
    // against a local server: a check must not close the engine that the next check uses.
    @Test
    fun `the default verifier checks LiteLLM tokens more than once`() = runTest {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/v1/models") { exchange ->
            val body = """{"object":"list","data":[]}""".toByteArray()
            exchange.responseHeaders.add(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val verifier = HttpRunTokenVerifier()
            val envParameters = RunEnvParameters(
                litellmToken = SecretToken("sk-lite"),
                litellmBaseUrl = "http://127.0.0.1:${server.address.port}/",
            )

            assertNull(verifier.verify(RunToken.Llm, envParameters))
            assertNull(verifier.verify(RunToken.Llm, envParameters))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `an accepted GitHub token passes the rate-limit check`() = runTest {
        val verifier = verifier { respondJson("""{"resources":{}}""") }

        val reason = verifier.verify(RunToken.GitHub, RunEnvParameters(githubToken = SecretToken("gh-tok")))

        assertNull(reason)
        val request = requests.single()
        assertEquals("https://api.github.com/rate_limit", request.url.toString())
        assertEquals("Bearer gh-tok", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `a rejected GitHub token is reported with its status`() = runTest {
        val verifier = verifier { respondJson("""{"message":"Bad credentials"}""", HttpStatusCode.Unauthorized) }

        val reason = verifier.verify(RunToken.GitHub, RunEnvParameters(githubToken = SecretToken("revoked")))

        assertEquals("HTTP 401", reason)
    }

    @Test
    fun `a YouTrack token is checked by asking YouTrack whose it is`() = runTest {
        val verifier = verifier { respondJson("""{"id":"1-1"}""") }

        val reason = verifier.verify(
            RunToken.YouTrack("https://youtrack.test/"),
            RunEnvParameters(youtrackToken = SecretToken("perm:yt")),
        )

        assertNull(reason)
        val request = requests.single()
        assertEquals("https://youtrack.test/api/users/me?fields=id", request.url.toString())
        assertEquals("Bearer perm:yt", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `a Jira token is checked against the run's own instance`() = runTest {
        val verifier = verifier { respondJson("""{"name":"someone"}""", HttpStatusCode.Unauthorized) }

        val reason = verifier.verify(RunToken.Jira("https://jira.test/jira/"), RunEnvParameters(jiraToken = SecretToken("jira-tok")))

        assertEquals("HTTP 401", reason)
        val request = requests.single()
        assertEquals("https://jira.test/jira/rest/api/2/myself", request.url.toString())
        assertEquals("Bearer jira-tok", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `any non-success status rejects the token`() = runTest {
        val verifier = verifier { respondJson("""{"error":"boom"}""", HttpStatusCode.InternalServerError) }

        val reason = verifier.verify(RunToken.Llm, RunEnvParameters(litellmToken = SecretToken("sk-lite"), litellmBaseUrl = "https://litellm.test/"))

        assertEquals("HTTP 500", reason)
    }

    @Test
    fun `an unreachable server rejects the token rather than letting the run through`() = runTest {
        val verifier = verifier { throw IOException("connection refused") }

        val reason = verifier.verify(RunToken.Llm, RunEnvParameters(litellmToken = SecretToken("sk-lite"), litellmBaseUrl = "https://litellm.test/"))

        assertEquals("no answer from the server: connection refused", reason)
    }
}

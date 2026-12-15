package org.jetbrains.research.benchmark.assistant.orchestrator.client

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Real socket, so the request line is asserted verbatim against the path the orchestrator declares. */
class OrchestratorHttpClientMembershipTest {

    private lateinit var server: HttpServer
    private lateinit var client: OrchestratorHttpClientImpl

    private val requestedPaths = ConcurrentLinkedQueue<String>()
    private var respond: (HttpExchange) -> Unit = { it.replyJson(200, """{"contains":false}""") }

    @BeforeTest
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requestedPaths.add(exchange.requestURI.toString())
            respond(exchange)
        }
        server.start()
        client = OrchestratorHttpClientImpl(baseUrl = "http://127.0.0.1:${server.address.port}")
    }

    @AfterTest
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `asks the collection's membership path and returns the answer`() = runTest {
        respond = { it.replyJson(200, """{"contains":true}""") }

        assertTrue(client.isTaskInCollection("col-1", "owner_repo-1"))
        assertEquals("/api/task-instances/collection/col-1/contains/owner_repo-1", requestedPaths.single())
    }

    @Test
    fun `a task the collection does not hold is reported as such`() = runTest {
        assertFalse(client.isTaskInCollection("col-1", "owner_repo-1"))
    }

    @Test
    fun `a server error fails instead of answering not held`() = runTest {
        respond = { it.replyJson(500, """{"error":"boom"}""") }

        assertFailsWith<IOException> { client.isTaskInCollection("col-1", "owner_repo-1") }
    }

    private fun HttpExchange.replyJson(status: Int, body: String) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}

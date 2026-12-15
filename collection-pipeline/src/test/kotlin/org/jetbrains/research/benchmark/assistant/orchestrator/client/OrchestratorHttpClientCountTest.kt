package org.jetbrains.research.benchmark.assistant.orchestrator.client

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Real socket, not a mock: the defect these counts replaced was a URL only the client believed in,
 * so the request line is asserted verbatim against the paths the orchestrator declares.
 */
class OrchestratorHttpClientCountTest {

    private lateinit var server: HttpServer
    private lateinit var client: OrchestratorHttpClientImpl

    private val requestedPaths = ConcurrentLinkedQueue<String>()
    private var respond: (HttpExchange) -> Unit = { it.replyJson(200, """{"count":0}""") }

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
    fun `batch count requests the batch count path and returns the count`() = runTest {
        respond = { it.replyJson(200, """{"count":7}""") }

        val count = client.countTaskInstancesByBatchId("batch-1", TaskStatus.PENDING)

        assertEquals(7, count)
        assertEquals("/api/task-instances/batch/batch-1/count?status=PENDING", requestedPaths.single())
    }

    @Test
    fun `collection count requests the collection count path and returns the count`() = runTest {
        respond = { it.replyJson(200, """{"count":4}""") }

        val count = client.countTaskInstancesByCollectionId("col-1", TaskStatus.PENDING)

        assertEquals(4, count)
        assertEquals("/api/task-instances/collection/col-1/count?status=PENDING", requestedPaths.single())
    }

    @Test
    fun `the status filter is carried on the query string`() = runTest {
        client.countTaskInstancesByCollectionId("col-1", TaskStatus.RUNNING)

        assertEquals("/api/task-instances/collection/col-1/count?status=RUNNING", requestedPaths.single())
    }

    @Test
    fun `a 404 fails instead of counting zero`() = runTest {
        respond = { it.replyJson(404, """{"error":"not found"}""") }

        assertFailsWith<IOException> { client.countTaskInstancesByCollectionId("col-1", TaskStatus.PENDING) }
    }

    @Test
    fun `a response without a count fails instead of counting zero`() = runTest {
        respond = { it.replyJson(200, """{"total":9}""") }

        assertFailsWith<IOException> { client.countTaskInstancesByCollectionId("col-1", TaskStatus.PENDING) }
    }

    @Test
    fun `a server error fails instead of counting zero`() = runTest {
        respond = { it.replyJson(500, """{"error":"boom"}""") }

        assertFailsWith<IOException> { client.countTaskInstancesByBatchId("batch-1", TaskStatus.PENDING) }
    }

    private fun HttpExchange.replyJson(status: Int, body: String) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}

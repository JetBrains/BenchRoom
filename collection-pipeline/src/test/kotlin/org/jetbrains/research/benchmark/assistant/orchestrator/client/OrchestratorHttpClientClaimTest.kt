package org.jetbrains.research.benchmark.assistant.orchestrator.client

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The build id is what lets the orchestrator refuse claims from a build it has recorded as ended. */
class OrchestratorHttpClientClaimTest {

    private lateinit var server: HttpServer
    private val requestedPaths = ConcurrentLinkedQueue<String>()

    @BeforeTest
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requestedPaths.add(exchange.requestURI.toString())
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
    }

    @AfterTest
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `a worker in a TeamCity build claims as that build`() = runTest {
        val result = client(teamCityBuildId = "48211").claimNextTaskInstance("batch-1", ValidationStage.DOCKERFILE_VALIDATION)

        assertIs<ClaimResult.NoPendingTasks>(result)
        assertEquals("/api/task-instances/batch/batch-1/claim?stage=DOCKERFILE_VALIDATION&buildId=48211", requestedPaths.single())
    }

    @Test
    fun `a worker outside TeamCity claims without a build id`() = runTest {
        client(teamCityBuildId = null).claimNextTaskInstance("batch-1", ValidationStage.DOCKERFILE_VALIDATION)

        assertEquals("/api/task-instances/batch/batch-1/claim?stage=DOCKERFILE_VALIDATION", requestedPaths.single())
    }

    private fun client(teamCityBuildId: String?) =
        OrchestratorHttpClientImpl(baseUrl = "http://127.0.0.1:${server.address.port}", teamCityBuildId = teamCityBuildId)
}

package org.jetbrains.research.benchmark.assistant.orchestrator.client

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import kotlin.time.Instant
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration

class OrchestratorHttpClientWriteRetryTest {

    private lateinit var server: HttpServer
    private lateinit var client: OrchestratorHttpClientImpl

    private val requests = AtomicInteger()
    private var statusForRequest: (Int) -> Int = { 200 }

    @BeforeTest
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.reply(statusForRequest(requests.incrementAndGet()))
        }
        server.start()
        client = clientFor("http://127.0.0.1:${server.address.port}")
    }

    @AfterTest
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `a server error is retried until the write succeeds`() = runTest {
        statusForRequest = { attempt -> if (attempt == 1) 503 else 200 }

        client.updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.SUCCESS)

        assertEquals(2, requests.get())
    }

    @Test
    fun `a rate-limited write is retried`() = runTest {
        statusForRequest = { attempt -> if (attempt < 3) 429 else 200 }

        client.updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.SUCCESS)

        assertEquals(3, requests.get())
    }

    @Test
    fun `a task instance write throws once retries run out`() = runTest {
        statusForRequest = { 500 }

        val failure = assertFailsWith<IOException> {
            client.updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.SUCCESS)
        }

        assertEquals(3, requests.get())
        assertContains(failure.message.orEmpty(), "500")
    }

    @Test
    fun `a rejected task instance write throws without retrying`() = runTest {
        statusForRequest = { 400 }

        assertFailsWith<IOException> { client.updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.SUCCESS) }

        assertEquals(1, requests.get())
    }

    @Test
    fun `a claimed task that is gone throws TaskRemovedException without retrying`() = runTest {
        statusForRequest = { 410 }

        assertFailsWith<TaskRemovedException> {
            client.updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.PENDING)
        }

        assertEquals(1, requests.get())
    }

    @Test
    fun `an unreachable orchestrator fails the task instance write`() = runTest {
        val port = server.address.port
        server.stop(0)

        assertFailsWith<IOException> {
            clientFor("http://127.0.0.1:$port").updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.SUCCESS)
        }
    }

    @Test
    fun `every task instance write is retried`() = runTest {
        val task = TaskInstance(
            instanceId = "task-1",
            status = TaskStatus.PENDING,
            changeId = "1",
            repo = "owner/repo",
            baseCommit = "sha",
            patch = "patch",
            problemStatement = "problem",
            createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        )
        val outcome = ExecutionValidationMemoryStatus.Accepted(
            taskInstanceId = "task-1",
            validationStrategy = ValidationStrategy.SWE_BENCH,
            tests = SWETask.Tests(failToPass = emptyList(), passToPass = emptyList()),
            environment = Environment("FROM ubuntu:22.04"),
        )
        val writes: List<suspend () -> Unit> = listOf(
            { client.uploadTaskInstances("col-1", "run-1", listOf(task)) },
            { client.updateTaskInstanceStatus("col-1", "task-1", "batch-1", TaskStatus.FAILED) },
            { client.recordValidationOutcome("col-1", outcome, task, "batch-1") },
        )

        for (write in writes) {
            requests.set(0)
            statusForRequest = { attempt -> if (attempt == 1) 503 else 200 }
            write()
            assertEquals(2, requests.get())
        }
    }

    @Test
    fun `a best-effort write returns false once retries run out`() = runTest {
        statusForRequest = { 500 }

        val saved = client.saveProjectSetupCommands(ProjectSetupCommands("owner", "repo", emptyMap()))

        assertFalse(saved)
        assertEquals(3, requests.get())
    }

    private fun clientFor(baseUrl: String) =
        OrchestratorHttpClientImpl(baseUrl = baseUrl, writeRetryDelays = listOf(Duration.ZERO, Duration.ZERO))

    private fun HttpExchange.reply(status: Int) {
        val bytes = "{}".toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}

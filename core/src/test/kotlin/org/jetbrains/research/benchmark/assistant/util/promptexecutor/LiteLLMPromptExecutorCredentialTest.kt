package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import ai.koog.prompt.dsl.prompt
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.util.LiteLLMConfig
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Through the real OpenAI client against a local server standing in for LiteLLM, as the client wraps HTTP failures. */
class LiteLLMPromptExecutorCredentialTest {

    private lateinit var server: HttpServer

    private var respond: (HttpExchange) -> Unit = {}

    @BeforeTest
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> respond(exchange) }
        server.start()
    }

    @AfterTest
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `a rejected LiteLLM key stops the call, naming the LiteLLM token`() = runTest {
        respond = { it.replyJson(401, """{"error":{"message":"Authentication Error, Invalid proxy server token passed","code":"401"}}""") }

        val rejection = assertFailsWith<CredentialRejectedException> { executeOnePrompt() }

        assertContains(rejection.message.orEmpty(), "LITELLM_API_KEY")
    }

    @Test
    fun `any other failure is left to the caller`() = runTest {
        respond = { it.replyJson(500, """{"error":{"message":"upstream failed","code":"500"}}""") }

        val failure = assertFailsWith<Exception> { executeOnePrompt() }

        assertFalse(failure is CredentialRejectedException)
    }

    private suspend fun executeOnePrompt() {
        val executor = LiteLLMPromptExecutor.create(LiteLLMConfig(baseUrl = "http://127.0.0.1:${server.address.port}/", apiKey = "sk-old"))
        executor.use { it.execute(prompt(id = "test") { user("hi") }, BenchRoomModels.Opus4_5.llModel, emptyList()) }
    }

    private fun HttpExchange.replyJson(status: Int, body: String) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}

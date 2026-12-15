package org.jetbrains.research.benchmark.assistant.vcs.provider.jira

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Against a local server standing in for the Jira instance, so its answers can be chosen. */
class JiraIssueServiceCredentialTest {

    private lateinit var server: HttpServer

    private var respond: (HttpExchange) -> Unit = { it.replyJson(200, """{"key":"ABC-1"}""") }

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
    fun `a 401 to the token stops the search, naming the Jira token`() = runTest {
        respond = { it.replyJson(401, """{"errorMessages":["You are not authenticated."],"errors":{}}""") }

        val rejection = assertFailsWith<CredentialRejectedException> {
            service(token = "expired-token").issueExists("owner", "repo", "ABC-1")
        }

        assertContains(rejection.message.orEmpty(), "JIRA_TOKEN")
    }

    // How issues.apache.org answers an anonymous request for an issue it does not show, such as UTF-8.
    @Test
    fun `a 401 to an anonymous request reads as a missing issue`() = runTest {
        respond = {
            it.replyJson(
                401,
                """{"errorMessages":["You do not have the permission to see the specified issue.","Login Required"],"errors":{}}""",
            )
        }

        assertFalse(service(token = null).issueExists("owner", "repo", "UTF-8"))
    }

    @Test
    fun `an issue the instance does not have reads as missing`() = runTest {
        respond = {
            it.replyJson(404, """{"errorMessages":["Issue does not exist or you do not have permission to see it."],"errors":{}}""")
        }

        assertFalse(service(token = "valid-token").issueExists("owner", "repo", "ABC-99999"))
    }

    private fun service(token: String?) = JiraIssueService("http://127.0.0.1:${server.address.port}/", token)

    private fun HttpExchange.replyJson(status: Int, body: String) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}

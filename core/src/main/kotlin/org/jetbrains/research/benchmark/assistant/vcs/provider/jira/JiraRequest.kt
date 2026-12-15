package org.jetbrains.research.benchmark.assistant.vcs.provider.jira

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.util.getJiraTokenOrNull
import org.jetbrains.research.benchmark.assistant.vcs.checkAuthorization
import org.jetbrains.research.benchmark.assistant.vcs.performHttpRequestWithRetry

/**
 * Fetches and decodes JSON from the REST API v2 of a Jira instance.
 *
 * @param instanceUrl base URL of the Jira instance, for example `https://issues.apache.org/jira/`.
 * @param path the API path below `rest/api/2`, for example `issue/HADOOP-1234`.
 * @param fields the Jira fields to include in the response; all of them when null.
 * @param expand the Jira `expand` parameter, for example `renderedFields`; omitted when null.
 * @param token the Jira token, null for an anonymous request. Instances that serve their issues publicly (such as
 * the default one, issues.apache.org) need no token, so authenticate only when one is configured.
 */
internal suspend inline fun <reified T : Any> fetchJsonFromJira(
    instanceUrl: String,
    path: String = "",
    fields: List<String>? = null,
    expand: String? = null,
    token: String? = getJiraTokenOrNull(),
): T {
    val json = Json { ignoreUnknownKeys = true }
    val client = HttpClient()
    val baseUrl = "${instanceUrl.trimEnd('/')}/rest/api/2/$path"
    val query = listOfNotNull(
        fields?.let { "fields=${it.joinToString(",")}" },
        expand?.let { "expand=$it" },
    ).joinToString("&").let { if (it.isEmpty()) "" else "?$it" }
    client.use {
        val response = performHttpRequestWithRetry(
            requestType = client::get,
            url = "$baseUrl$query",
            acceptHeader = "application/json",
            authRequired = token != null,
            token = token,
        )
        // Without a token, issues.apache.org answers 401 for every issue it does not show anonymously, `UTF-8`
        // included, so only a 401 to a request that carried the token says the token is wrong.
        if (token != null) response.checkAuthorization("Jira at $instanceUrl rejected the Jira token (JIRA_TOKEN)")
        return json.decodeFromString(response.bodyAsText())
    }
}

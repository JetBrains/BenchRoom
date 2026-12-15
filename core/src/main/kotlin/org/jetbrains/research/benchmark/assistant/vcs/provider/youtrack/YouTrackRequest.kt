package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.util.getYouTrackToken
import org.jetbrains.research.benchmark.assistant.vcs.checkAuthorization
import org.jetbrains.research.benchmark.assistant.vcs.performHttpRequestWithRetry

internal suspend inline fun <reified T : Any> fetchJsonFromYoutrack(
    baseUrl: String,
    path: String = "",
    fields: List<String>? = null
): T {
    val json = Json { ignoreUnknownKeys = true }
    val client = HttpClient()
    val url = "${baseUrl.trimEnd('/')}/api/$path"
    val fields = fields?.let { "?fields=${fields.joinToString(",")}" } ?: ""
    client.use {
        val response = performHttpRequestWithRetry(
            requestType = client::get,
            url = "$url$fields",
            acceptHeader = "application/json",
            authRequired = true,
            token = getYouTrackToken(),
        )
        response.checkAuthorization("YouTrack rejected the YouTrack token (YOUTRACK_TOKEN)")
        return json.decodeFromString(response.bodyAsText())
    }
}

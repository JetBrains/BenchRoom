#!/usr/bin/env kotlin

@file:DependsOn("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.system.exitProcess

val configName = args.getOrNull(0) ?: "default"
val baseUrl = args.getOrNull(1) ?: "http://localhost:8080"
// Optional "user:password" for HTTP Basic auth (required when pointing at a deployment that requires it).
val basicCredentials = args.getOrNull(2)

println("Config name: $configName")
println("Base URL: $baseUrl")
if (basicCredentials != null) println("Basic auth: enabled")

val configDir = File("collection-pipeline/src/main/resources/config/$configName")
if (!configDir.exists() || !configDir.isDirectory) {
    System.err.println("Error: Config directory not found: ${configDir.absolutePath}")
    exitProcess(1)
}

val mappings = mapOf(
    "main.json" to "main",
    "commitsearch.json" to "commit_search",
    "prsearch.json" to "pr_search",
    "reposearch.json" to "repo_search",
    "taskgeneration.json" to "task_generation",
    "executionvalidation.json" to "execution_validation",
    // quality.json and run.json are deliberately absent: the orchestrator stores neither. Quality
    // gates are read straight from the config directory by the standalone qualityCheck task, and
    // run.json is the per-run half, sent when a run is started rather than saved on the preset.
    "docker.json" to "docker",
)

val json = Json {
    prettyPrint = true
    ignoreUnknownKeys = true
}

fun readJsonFile(fileName: String): JsonElement {
    val configFile = File(configDir, fileName)
    val defaultFile = File("collection-pipeline/src/main/resources/config/default", fileName)
    val file = when {
        configFile.exists() -> configFile
        defaultFile.exists() -> {
            println("Config file ${configFile.absolutePath} is missing, using default: ${defaultFile.absolutePath}")
            defaultFile
        }
        else -> {
            System.err.println("Error: Required config file missing: ${configFile.absolutePath}")
            System.err.println("Also missing default config file: ${defaultFile.absolutePath}")
            exitProcess(1)
        }
    }

    return try {
        json.parseToJsonElement(file.readText())
    } catch (e: Exception) {
        System.err.println("Error parsing ${file.name}: ${e.message}")
        exitProcess(1)
    }
}

val requestBodyMap = mutableMapOf<String, JsonElement>()
requestBodyMap["name"] = JsonPrimitive(configName)
requestBodyMap["description"] = JsonPrimitive("$configName config")

for ((fileName, fieldName) in mappings) {
    requestBodyMap[fieldName] = readJsonFile(fileName)
}

val requestBody = JsonObject(requestBodyMap)
val requestBodyString = json.encodeToString(JsonObject.serializer(), requestBody)

println("\nGenerated JSON payload:")
println(requestBodyString)

val client = HttpClient.newBuilder().build()
val requestBuilder = HttpRequest.newBuilder()
    .uri(URI.create("$baseUrl/api/presets"))
    .header("Content-Type", "application/json")
if (basicCredentials != null) {
    val encoded = java.util.Base64.getEncoder().encodeToString(basicCredentials.toByteArray())
    // Authorization gets the request past a reverse proxy's basic-auth check but may be stripped there;
    // X-Basic-Authorization carries the same value through to the backend.
    requestBuilder.header("Authorization", "Basic $encoded")
    requestBuilder.header("X-Basic-Authorization", "Basic $encoded")
}
val request = requestBuilder
    .POST(HttpRequest.BodyPublishers.ofString(requestBodyString))
    .build()

println("\nSending POST request to $baseUrl/api/presets...")

try {
    val response = client.send(request, HttpResponse.BodyHandlers.ofString())

    println("Response Status: ${response.statusCode()}")
    println("Response Body:")
    println(response.body())

    if (response.statusCode() !in 200..299) {
        System.err.println("Error: Request failed with status ${response.statusCode()}")
        exitProcess(1)
    } else {
        println("\nConfig uploaded successfully!")
    }
} catch (e: Exception) {
    System.err.println("Error sending request: ${e.message}")
    exitProcess(1)
}

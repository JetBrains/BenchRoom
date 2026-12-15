package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.ErrorResponse
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("org.jetbrains.research.benchmark.assistant.orchestrator.api")

/**
 * How every request and response body on the API is (de)serialized.
 *
 * Strict on unknown keys: a setting under an undeclared name would otherwise be dropped silently,
 * starting a run configured differently from what the caller asked for.
 */
@OptIn(ExperimentalSerializationApi::class)
val apiJson = Json {
    prettyPrint = true
    ignoreUnknownKeys = false
    encodeDefaults = true
    decodeEnumsCaseInsensitive = true
}

/**
 * Configure Ktor plugins: JSON serialization and error handling.
 */
fun Application.configurePlugins() {
    install(ContentNegotiation) {
        json(apiJson)
    }

    install(StatusPages) {
        // A decoding failure arrives wrapped in BadRequestException, or bare when decoded directly.
        exception<BadRequestException> { call, cause ->
            call.respondMalformedBody(cause)
        }
        exception<SerializationException> { call, cause ->
            call.respondMalformedBody(cause)
        }
        exception<Throwable> { call, cause ->
            logger.error("Unhandled error: ${cause.message}", cause)
            call.respond(
                HttpStatusCode.InternalServerError,
                ErrorResponse((cause.message ?: "Internal server error"))
            )
        }
    }
}

private suspend fun ApplicationCall.respondMalformedBody(cause: Throwable) {
    val chain = generateSequence(cause) { it.cause }
    // The wrapper only names the class that failed to convert; the serialization cause names the
    // offending key. Its message then advises setting ignoreUnknownKeys, which is not the caller's call.
    val detail = (chain.filterIsInstance<SerializationException>().firstOrNull()?.message
        ?: chain.mapNotNull { it.message }.lastOrNull())
        ?.lineSequence()?.first()
        ?: "could not be parsed"
    logger.info("Rejected request body: $detail")
    respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid request body: $detail"))
}

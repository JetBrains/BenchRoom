package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.http.HttpStatusCode
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ErrorKind

fun ErrorKind.toHttpStatusCode(): HttpStatusCode = when (this) {
    ErrorKind.Invalid -> HttpStatusCode.BadRequest
    ErrorKind.NotFound -> HttpStatusCode.NotFound
    ErrorKind.Conflict -> HttpStatusCode.Conflict
    ErrorKind.ExternalFailure -> HttpStatusCode.BadGateway
}

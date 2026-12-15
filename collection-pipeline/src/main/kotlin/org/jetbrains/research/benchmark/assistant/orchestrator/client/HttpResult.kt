package org.jetbrains.research.benchmark.assistant.orchestrator.client

import io.ktor.http.HttpStatusCode

sealed class HttpResult<out T> {
    data class Success<T>(val body: T) : HttpResult<T>()
    data object NoContent : HttpResult<Nothing>()
    data object NotFound : HttpResult<Nothing>()
    data class Error(val status: HttpStatusCode, val body: String?) : HttpResult<Nothing>()
}

fun <T> HttpResult<T>.bodyOrNull(): T? = (this as? HttpResult.Success<T>)?.body

val HttpResult<*>.isSuccess: Boolean get() = this is HttpResult.Success || this === HttpResult.NoContent

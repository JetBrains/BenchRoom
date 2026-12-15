package org.jetbrains.research.benchmark.assistant.orchestrator.service

sealed class ServiceResult<out T> {
    data class Success<T>(val value: T) : ServiceResult<T>()

    /** [code] is set only where a client has to tell this error apart from the rest, see [ErrorCodes]. */
    data class Error(val message: String, val kind: ErrorKind, val code: String? = null) : ServiceResult<Nothing>()
}

object ErrorCodes {
    const val TOKEN_CHECK_FAILED = "TOKEN_CHECK_FAILED"
}

enum class ErrorKind {
    Invalid,
    NotFound,
    Conflict,
    /** A system the service depends on, such as TeamCity, failed; the request itself may be fine. */
    ExternalFailure,
}

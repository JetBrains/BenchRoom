package org.jetbrains.research.benchmark.assistant.common.logging

import kotlin.reflect.KClass
import org.slf4j.Logger
import org.slf4j.LoggerFactory as Slf4jLoggerFactory

class BenchRoomLogger internal constructor(private val delegate: Logger) {
    fun debug(message: () -> Any?) {
        if (delegate.isDebugEnabled) delegate.debug(message().toString())
    }

    fun info(message: () -> Any?) {
        if (delegate.isInfoEnabled) delegate.info(message().toString())
    }

    fun warning(message: () -> Any?) {
        if (delegate.isWarnEnabled) delegate.warn(message().toString())
    }

    fun warning(cause: Throwable, message: () -> Any?) {
        if (delegate.isWarnEnabled) delegate.warn(message().toString(), cause)
    }

    fun error(message: () -> Any?) {
        if (delegate.isErrorEnabled) delegate.error(message().toString())
    }

    fun error(cause: Throwable, message: () -> Any?) {
        if (delegate.isErrorEnabled) delegate.error(message().toString(), cause)
    }
}

object LoggerFactory {
    fun create(name: String): BenchRoomLogger = BenchRoomLogger(Slf4jLoggerFactory.getLogger(name))

}

fun LoggerFactory.create(type: KClass<*>): BenchRoomLogger =
    create(type.qualifiedName ?: type.java.name)
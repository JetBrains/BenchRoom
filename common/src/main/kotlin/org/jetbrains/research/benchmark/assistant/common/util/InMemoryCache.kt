package org.jetbrains.research.benchmark.assistant.common.util

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter

/**
 * - Caches the results of function calls.
 * Most functions can be wrapped with [getOrPutSuspend] and then
 * they will return a cached value when it is called again with the same arguments instead of executing its body.
 * - However, it does not work for functions returning cold kotlin flows because contents of flow {} block are
 * executed on each resulting flow collection.
 * - It is recommended to use different instances of this class in different places of the project
 * to avoid memory leaks.
 * So that each instance is automatically cleared by the garbage collector once the cache is no longer needed.
 */
class InMemoryCache {
    private val cache: ConcurrentMap<CacheKey, Any> = ConcurrentHashMap()

    @Suppress("UNCHECKED_CAST")
    suspend fun <R> getOrPutSuspend(
        function: KFunction<*>,
        vararg args: Any?,
        supplier: suspend () -> R
    ): R {
        val key = CacheKey(FunctionId.fromFunction(function), args.toList())
        val existing = cache[key]
        if (existing != null) return existing as R
        val value = supplier()
        if (value != null) {
            cache.putIfAbsent(key, value as Any)
        }
        return value
    }

    private data class CacheKey(
        val functionId: FunctionId,
        val args: List<Any?>
    )

    private data class FunctionId(
        val name: String,
        val parameterTypes: List<String>,
        val returnType: String,
        val isSuspend: Boolean
    ) {
        companion object {
            fun fromFunction(funRef: KFunction<*>): FunctionId {
                val name = funRef.name
                val parameterTypes = funRef.parameters
                    .filter { it.kind == KParameter.Kind.VALUE }
                    .map { it.type.toString() }
                val returnType = funRef.returnType.toString()
                return FunctionId(name, parameterTypes, returnType, funRef.isSuspend)
            }
        }
    }
}
package org.jetbrains.research.benchmark.assistant.util

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.BenchRoomLogger

@Suppress("NOTHING_TO_INLINE")
// This function needs to be inlined, otherwise it will always take the name of the current file
inline fun LoggerFactory.createFileLogger(): BenchRoomLogger =
    this.create({}::class.java.enclosingClass.name)

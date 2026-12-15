package org.jetbrains.research.benchmark.assistant.tasks

abstract class DatasetException(message: String) : Exception(message)

class DatasetNotSupportedException(
    message: String? = null
) : DatasetException(message ?: "The provided dataset is not supported!")
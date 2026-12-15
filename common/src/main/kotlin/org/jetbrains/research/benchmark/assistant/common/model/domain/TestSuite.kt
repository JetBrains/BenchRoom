package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable

@Serializable
data class TestSuite(
    val name: String,
    val executionCommand: String? = null,
    val testCompilationCommand: String? = null,
)
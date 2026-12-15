package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable

/** The validation stages a task goes through, in order. */
@Serializable
enum class ValidationStage { EXECUTION_VALIDATION, DOCKERFILE_VALIDATION, IMAGE_BAKE }

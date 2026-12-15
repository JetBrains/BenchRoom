package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

/**
 * The outcome of validating a single task instance with one [ValidationStrategy]. A worker reports
 * it for the task it validated; an acceptance is also kept apart from any dataset, so that a run
 * reusing existing tasks takes it over for the same task under the same strategy instead of
 * validating it again. A rejection is never reused: the task is validated again.
 */
@Serializable
sealed class ExecutionValidationMemoryStatus {
    abstract val taskInstanceId: String
    abstract val validationStrategy: ValidationStrategy

    @Serializable
    @SerialName("rejected")
    data class Rejected(
        override val taskInstanceId: String,
        override val validationStrategy: ValidationStrategy,
        val comment: String,
    ) : ExecutionValidationMemoryStatus()

    /** [tests] and [environment] are what the validation produced, reused as they are. */
    @Serializable
    @SerialName("accepted")
    data class Accepted(
        override val taskInstanceId: String,
        override val validationStrategy: ValidationStrategy,
        val tests: SWETask.Tests,
        val environment: Environment,
    ) : ExecutionValidationMemoryStatus()
}

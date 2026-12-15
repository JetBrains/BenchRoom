package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationParameters

/** Which of the collection's tasks a validation run takes: the first pending ones, or the ones the caller chose. */
@Serializable
sealed interface ValidationTasks {
    fun toValidationParameters(maxParallelTeamCityBuilds: Int?): ValidationParameters

    /** Without a [count], as many as are pending, up to the most one run may hold. */
    @Serializable
    @SerialName("first_pending")
    data class FirstPending(val count: Int? = null) : ValidationTasks {
        override fun toValidationParameters(maxParallelTeamCityBuilds: Int?) =
            ValidationParameters(maxTasksToValidate = count, maxParallelTeamCityBuilds = maxParallelTeamCityBuilds)
    }

    /**
     * A chosen task the run cannot take, because another run holds it or it is validated already, is skipped. One the
     * collection does not hold fails the whole request.
     */
    @Serializable
    @SerialName("chosen")
    data class Chosen(val taskInstanceIds: List<String>) : ValidationTasks {
        override fun toValidationParameters(maxParallelTeamCityBuilds: Int?): ValidationParameters {
            val chosen = taskInstanceIds.distinct()
            return ValidationParameters(
                maxTasksToValidate = chosen.size,
                maxParallelTeamCityBuilds = maxParallelTeamCityBuilds,
                chosenTaskInstanceIds = chosen,
            )
        }
    }
}

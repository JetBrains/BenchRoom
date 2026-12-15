package org.jetbrains.research.benchmark.assistant.statistics

import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason

/** A task's outcome as the run statistics record it. [toString] is the key the statistics count rejections by. */
sealed interface TaskValidationOutcome {

    data object Accepted : TaskValidationOutcome {
        override fun toString(): String = "accepted"
    }

    /** Memory holds an earlier acceptance under the same strategy, so the task isn't validated again. */
    data object PreviouslyAccepted : TaskValidationOutcome {
        override fun toString(): String = "previously_accepted"
    }

    data class Rejected(val reason: RejectionReason) : TaskValidationOutcome {
        override fun toString(): String = reason.toString()
    }

    data class DockerfileValidationFailed(val reason: String) : TaskValidationOutcome {
        override fun toString(): String = "dockerfile_validation_failed"
    }
}

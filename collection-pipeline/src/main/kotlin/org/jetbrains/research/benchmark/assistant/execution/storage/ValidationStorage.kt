package org.jetbrains.research.benchmark.assistant.execution.storage

import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidatedTask
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.storage.MAX_ATTEMPTS
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

/**
 * The tasks validation works on, from the moment the search finds them until they are accepted or rejected. Each
 * validation stage claims the tasks waiting for it, and a task moves on to the next stage with what the stage found,
 * so a run that stops resumes every task at the stage it was at. The found tasks are the dataset being collected,
 * whatever state they are in, which is what [containsTask] answers about.
 */
interface ValidationStorage : DatasetMembership {
    /** Adds the tasks the search found, to wait for execution validation. */
    suspend fun addFoundTasks(tasks: List<SWETaskBuilder>)

    /** How many found tasks still wait for validation; the search stops looking once there are enough. */
    suspend fun countTasksWaitingForValidation(): Int

    /** Each takes the next task waiting for its stage, or returns null when there is none. */
    suspend fun claimForExecutionValidation(): SearchItem<SWETaskBuilder>?
    suspend fun claimForDockerfileValidation(): SearchItem<ExecutionValidatedTask>?
    suspend fun claimForImageBake(): SearchItem<DockerfileValidatedTask>?

    /** Moves a task execution validation accepted to Dockerfile validation, keeping what execution validation found. */
    suspend fun moveToDockerfileValidation(validated: ExecutionValidatedTask)

    /** Moves a task whose Dockerfile was validated to the image bake, keeping its Dockerfile. */
    suspend fun moveToImageBake(validated: DockerfileValidatedTask)

    /*
     * What happened to a task this worker claimed for [stage].
     */

    /**
     * The task passed its last stage: [task] is written to the dataset and the task is SUCCESS, together. Accepted
     * under [strategy], the acceptance is also kept for runs that reuse accepted tasks; a task from an input dataset was
     * validated elsewhere and has none.
     */
    suspend fun accept(stage: ValidationStage, task: SWETask, strategy: ValidationStrategy?)

    /**
     * Validating the task decided against it: it is FAILED with [rejection]'s reason, and loses its results. [task] goes
     * along for what validation set on it, the clone URL it chose above all.
     */
    suspend fun reject(stage: ValidationStage, task: SWETaskBuilder, rejection: ExecutionValidationMemoryStatus.Rejected)

    /** A later stage gave up on the task without deciding against it, as a failed bake does: it is FAILED. */
    suspend fun fail(stage: ValidationStage, instanceId: String)

    /**
     * Counts a failed try at [stage]. The task waits for the stage again, or is failed once it has had [MAX_ATTEMPTS]
     * tries. [attempt] is how many tries the claim said it had before. Returns true when that was its last try.
     */
    suspend fun recordFailedAttempt(stage: ValidationStage, instanceId: String, attempt: Int): Boolean

    /** Puts the task back, without spending a try, when this worker could not finish it, as when it stops. */
    suspend fun putBack(stage: ValidationStage, instanceId: String)
}

/** [accept]s or [reject]s [task] by [outcome]. An acceptance's tests and environment are set on [task] before it is written. */
internal suspend fun ValidationStorage.record(stage: ValidationStage, task: SWETaskBuilder, outcome: ExecutionValidationMemoryStatus) {
    when (outcome) {
        is ExecutionValidationMemoryStatus.Accepted -> {
            task.tests = outcome.tests
            task.repository.environment = outcome.environment
            accept(stage, task.build(), outcome.validationStrategy)
        }
        is ExecutionValidationMemoryStatus.Rejected -> reject(stage, task, outcome)
    }
}

/** The acceptance other runs reuse: [task]'s tests and environment, under [strategy]. */
internal fun acceptance(task: SWETask, strategy: ValidationStrategy) = ExecutionValidationMemoryStatus.Accepted(
    taskInstanceId = task.instanceId,
    validationStrategy = strategy,
    tests = task.tests,
    environment = checkNotNull(task.repository.environment) { "An accepted task must have its environment set" },
)

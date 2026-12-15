package org.jetbrains.research.benchmark.assistant.smoke

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.record
import org.jetbrains.research.benchmark.assistant.common.smoke.SmokeFixture
import org.jetbrains.research.benchmark.assistant.tasks.builder.CodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.RepositoryBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import kotlin.time.Clock

suspend fun smokeSearchProcess(runId: String, storage: ValidationStorage) {
    storage.addFoundTasks(listOf(smokeTask(SmokeFixture.ACCEPTED, runId), smokeTask(SmokeFixture.REJECTED, runId)))
}

suspend fun smokeValidationProcess(storage: ValidationStorage) {
    while (true) {
        val item = storage.claimForExecutionValidation() ?: break
        val instanceId = item.value.instanceId
        val outcome = when {
            instanceId.startsWith(SmokeFixture.ACCEPTED_TASK_PREFIX) -> ExecutionValidationMemoryStatus.Accepted(
                taskInstanceId = instanceId,
                validationStrategy = SmokeFixture.VALIDATION_STRATEGY,
                tests = SWETask.Tests(
                    failToPass = SmokeFixture.failToPass(SmokeFixture.ACCEPTED),
                    passToPass = SmokeFixture.passToPass(SmokeFixture.ACCEPTED),
                ),
                environment = SmokeFixture.environment,
            )

            instanceId.startsWith(SmokeFixture.REJECTED_TASK_PREFIX) -> ExecutionValidationMemoryStatus.Rejected(
                taskInstanceId = instanceId,
                validationStrategy = SmokeFixture.VALIDATION_STRATEGY,
                comment = "Rejected by the smoke validation fixture",
            )

            else -> error("Smoke validation received an unexpected task '$instanceId'")
        }
        // One write: the remote check may stop polling as soon as it observes the terminal status.
        storage.record(ValidationStage.EXECUTION_VALIDATION, item.value, outcome)
    }
}

private fun smokeTask(outcome: String, runId: String): SWETaskBuilder {
    val changeId = SmokeFixture.changeId(outcome, runId)
    return SWETaskBuilder(
        owner = SmokeFixture.OWNER,
        repoName = SmokeFixture.REPO_NAME,
        changeId = changeId,
        instanceId = SmokeFixture.instanceId(outcome, runId),
        repository = RepositoryBuilder(
            owner = SmokeFixture.OWNER,
            name = SmokeFixture.REPO_NAME,
            commit = SmokeFixture.BASE_COMMIT,
            url = SmokeFixture.URL,
            environment = null,
        ),
        codeChange = CodeChangeBuilder(
            changeId = changeId,
            codePatch = SmokeFixture.PATCH,
            testPatch = SmokeFixture.TEST_PATCH,
            createdAt = Clock.System.now(),
            resolvingIssueIds = emptyList(),
            isCommit = true,
        ),
        problemContext = SWETask.ProblemContext(
            problemStatement = SmokeFixture.problemStatement(outcome),
            hintsText = null,
            tags = SmokeFixture.tags(outcome),
        ),
        tests = null,
    )
}

internal const val SMOKE_MODE_ENV = "BENCHROOM_SMOKE_MODE"

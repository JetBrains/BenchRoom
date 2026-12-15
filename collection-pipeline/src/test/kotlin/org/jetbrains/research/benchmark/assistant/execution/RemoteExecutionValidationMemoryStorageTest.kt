package org.jetbrains.research.benchmark.assistant.execution

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteExecutionValidationMemoryStorageTest {

    private val orchestratorClient = mockk<OrchestratorHttpClient>()
    private val storage = RemoteExecutionValidationMemoryStorage(orchestratorClient)

    @Test
    fun `outcomes are left to the orchestrator, which reuses and records them itself`() = runTest {
        val acceptance = ExecutionValidationMemoryStatus.Accepted(
            taskInstanceId = "owner_repo-1",
            validationStrategy = ValidationStrategy.SWE_BENCH,
            tests = SWETask.Tests(failToPass = listOf(TestSuite("FailingTest")), passToPass = emptyList()),
            environment = Environment("FROM ubuntu:22.04"),
        )

        storage.saveStatus(acceptance)

        assertNull(storage.getStatus(acceptance.taskInstanceId, acceptance.validationStrategy))
        confirmVerified(orchestratorClient)
    }

    @Test
    fun `setup commands are kept on the orchestrator`() = runTest {
        val commands = ProjectSetupCommands("owner", "repo", mapOf("" to listOf("./gradlew build")))
        coEvery { orchestratorClient.saveProjectSetupCommands(commands) } returns true
        coEvery { orchestratorClient.getProjectSetupCommands("owner", "repo") } returns commands.commands

        storage.saveProjectSetupCommands(commands)

        assertEquals(commands.commands, storage.getProjectSetupCommands("owner", "repo"))
        coVerify { orchestratorClient.saveProjectSetupCommands(commands) }
    }
}

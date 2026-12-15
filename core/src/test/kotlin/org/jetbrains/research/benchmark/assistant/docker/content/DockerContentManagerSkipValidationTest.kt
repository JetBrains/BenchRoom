package org.jetbrains.research.benchmark.assistant.docker.content

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.docker.DockerContentRepairer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.execution.BaseImage
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyTaskBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DockerContentManagerSkipValidationTest {

    @Test
    fun `skipValidation returns the generated Dockerfile without validating or repairing it`() = runTest {
        val report = ExecutionValidationRuntimeReport(
            failToPass = emptyList(),
            passToPass = emptyList(),
            actions = emptyList(),
            baseImage = BaseImage("example:latest", "FROM example:latest", isDockerInDocker = false),
            setupCommands = emptyMap(),
        )
        val generator = mockk<DockerfileContentGenerator> {
            coEvery { generate(report) } returns GeneratedDockerfile("FROM example:latest", initScript = null, isDockerInDocker = false)
        }
        // Strict mocks: any call to the validator or the repairer fails the test.
        val manager = DockerContentManagerImpl(
            validator = mockk<ContainerValidator>(),
            generator = generator,
            repairer = mockk<DockerContentRepairer>(),
            skipValidation = true,
        )

        val result = manager.validate(dummyTaskBuilder(), report, mockk<DockerContainerService>())

        assertIs<ValidDockerfile>(result)
        assertEquals("FROM example:latest", result.content)
    }
}

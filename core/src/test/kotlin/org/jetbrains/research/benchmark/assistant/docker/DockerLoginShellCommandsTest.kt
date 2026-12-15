package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import kotlin.test.Test
import kotlin.test.assertEquals

class DockerLoginShellCommandsTest {

    @Test
    fun `without a Docker Hub user no registry login is generated`() {
        val commands = ContainerAction.DockerLogin(dockerHubUsername = null).shellCommands()

        assertEquals(emptyList(), commands)
    }

    @Test
    fun `with a Docker Hub user the login command is generated`() {
        val commands = ContainerAction.DockerLogin(dockerHubUsername = "hub-user").shellCommands()

        val dockerHubLogin = """
            sh -lc '
              cat /run/secrets/dockerhub_token \
                | docker login -u "hub-user" --password-stdin >/dev/null 2>&1 || true
            '
        """.trimIndent()
        assertEquals(listOf(dockerHubLogin), commands)
    }
}

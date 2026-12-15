package org.jetbrains.research.benchmark.assistant.docker.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

internal class SSHAgentImpl : SSHAgent {
    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(listOf("ssh-add", "-l")).start()
        val exitCode = process.waitFor()

        val sshAgentIsListening = exitCode == 0
        val sshSocketIsSet = System.getenv("SSH_AUTH_SOCK") != null

        sshAgentIsListening && sshSocketIsSet
    }



    override suspend fun getSocket(): String {
        if (!isAvailable()) throw IllegalStateException("SSH agent is not available")
        return System.getenv("SSH_AUTH_SOCK")
    }

    override fun socketToMount(dockerDesktop: Boolean): String? =
        if (dockerDesktop) DOCKER_DESKTOP_SOCKET
        else System.getenv("SSH_AUTH_SOCK")?.takeIf { it.isNotEmpty() && Files.exists(Path.of(it)) }

    private companion object {
        const val DOCKER_DESKTOP_SOCKET = "/run/host-services/ssh-auth.sock"
    }


}
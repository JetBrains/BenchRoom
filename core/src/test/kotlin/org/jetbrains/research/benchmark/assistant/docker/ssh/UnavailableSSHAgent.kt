package org.jetbrains.research.benchmark.assistant.docker.ssh


class UnavailableSSHAgent : SSHAgent {
    override suspend fun isAvailable(): Boolean = false

    override suspend fun getSocket(): String = "Not available"

    override fun socketToMount(dockerDesktop: Boolean): String? = null
}

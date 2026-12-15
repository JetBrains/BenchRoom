package org.jetbrains.research.benchmark.assistant.docker.ssh

interface SSHAgent {

    suspend fun isAvailable(): Boolean

    suspend fun isUnavailable(): Boolean = !isAvailable()

    suspend fun getSocket(): String

    /**
     * The host socket to mount for an image bake's init script: on Docker Desktop its own forwarded socket,
     * because a host path from `SSH_AUTH_SOCK` does not exist inside its VM; elsewhere `SSH_AUTH_SOCK` if that
     * socket exists, also without loaded keys.
     *
     * @return `null` when there is none
     */
    fun socketToMount(dockerDesktop: Boolean): String?
}
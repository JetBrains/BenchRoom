package org.jetbrains.research.benchmark.assistant.testutils

import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.runCommand

/**
 * IDs of the containers, running or not, that the `DockerContainerService` with [containerServiceId] started. The
 * service names a container before Docker creates it, so this also finds one whose start failed or was cancelled
 * before its ID came back, and never one another test started, whatever image they share.
 */
suspend fun serviceContainers(containerServiceId: String): List<String> {
    val result = runCommand("docker", "ps", "-aq", "--filter", "name=^$containerServiceId-container-")
    // An empty list must mean no container, not a docker ps that failed.
    check(result.exitCode == 0) { "docker ps failed (exit code ${result.exitCode}): ${result.stderr.trim()}" }
    return result.output.lines().filter { it.isNotBlank() }
}

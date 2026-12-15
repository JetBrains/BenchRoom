package org.jetbrains.research.benchmark.assistant.docker

internal abstract class DockerException(message: String) : Exception(message)

internal class FailedToCreateDockerContainerException(
    message: String = "Failed to create docker container."
) : DockerException(message)

internal class FailedToBuildDockerImageException(
    message: String = "Failed to build docker image."
) : DockerException(message)

/**
 * The git credential for the repository's host names variables the host lacks. Checked before the container starts,
 * since git would only report a failed login; another attempt would fail the same way, so the task fails at once.
 */
internal class GitCredentialMissingException(host: String, missing: List<String>) : DockerException(
    "The git credential for $host needs ${missing.joinToString(" and ")} in the environment"
)

/**
 * The image lacks [commitHash] and every try to fetch it from [repositoryUrl] failed. Another attempt of the task
 * would fail the same way, so the task fails at once.
 */
internal class CommitNotFetchableException(
    val commitHash: String,
    val repositoryUrl: String,
    withCredential: Boolean,
    gitOutput: String,
) : DockerException(
    "Commit $commitHash is not in the image and could not be fetched from $repositoryUrl " +
        "(${transport(repositoryUrl, withCredential)}):\n ${gitOutput.trim()}"
) {
    private companion object {
        fun transport(url: String, withCredential: Boolean) = when {
            url.startsWith("https://", ignoreCase = true) ->
                if (withCredential) "HTTPS with the configured git credential" else "HTTPS without a git credential"
            url.startsWith("ssh://") || Regex("^[^/:]+@[^/:]+:").containsMatchIn(url) -> "SSH through the forwarded SSH agent"
            else -> "local or other transport"
        }
    }
}

internal class FailedToCloneProjectException(
    message: String = "Failed to clone project. If cloning via ssh, make sure that your ssh-agent is listening.",
    resultOutput: String = ""
) : DockerException("$message:\n $resultOutput")
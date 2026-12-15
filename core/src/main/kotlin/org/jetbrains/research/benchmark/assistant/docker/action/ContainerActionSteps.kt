package org.jetbrains.research.benchmark.assistant.docker.action

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.docker.base64WriteCommand
import org.jetbrains.research.benchmark.assistant.docker.shQuote

/**
 * One shell command of a [ContainerAction].
 *
 * @property mustSucceed whether the action fails when this command does
 * @property needsSshAgent whether the command needs the SSH agent, as fetching a private repository does
 * @property gitCredential the login the command reads from the environment, instead of the SSH agent
 * @property silent whether the command is logged at debug level only
 */
data class ActionStep(
    val command: String,
    val mustSucceed: Boolean = false,
    val needsSshAgent: Boolean = false,
    val gitCredential: GitCredentialConfig? = null,
    val silent: Boolean = true,
)

/** How often a checkout tries to fetch a commit the image lacks, and how long it waits between the tries. */
internal const val FETCH_TRIES = 3
internal const val FETCH_RETRY_DELAY_SECONDS = 5

internal const val PATCH_FILE = "patch.diff"
internal const val POST_CLONE_SCRIPT_FILE = "post-clone.bash"

/**
 * The commands that perform this action, in order. The same list runs the action in a container and replays it
 * in a generated Dockerfile, so the two cannot drift apart.
 */
fun ContainerAction.steps(): List<ActionStep> = when (this) {
    is ContainerAction.Clone -> listOf(
        ActionStep("git init ."),
        ActionStep("git remote add origin $repositoryUrl"),
        fetchStep("${git(gitCredential)} fetch --depth 1 origin $commitHash", gitCredential),
        ActionStep("git checkout --detach FETCH_HEAD"),
    )
    // Two steps, so that a failure tells a commit that could not be fetched from one that could not be checked out.
    is ContainerAction.Checkout -> listOf(
        fetchStep(
            "git cat-file -e $commitHash^{commit} 2>/dev/null || " +
                "(for i in \$(seq 1 $FETCH_TRIES); do " +
                "${git(gitCredential)} fetch --no-tags ${repositoryUrl ?: "origin"} $commitHash && exit 0; " +
                "echo \"git fetch failed (try \$i of $FETCH_TRIES)\" >&2; " +
                "[ \$i -lt $FETCH_TRIES ] && sleep $FETCH_RETRY_DELAY_SECONDS; done; exit 1)",
            gitCredential,
        ),
        ActionStep("git checkout -f -q --detach $commitHash && git clean -fdq", mustSucceed = true),
    )
    ContainerAction.StartDockerDaemon -> listOf(
        ActionStep("dockerd-entrypoint.sh --dns 8.8.8.8 >/var/log/dockerd.log 2>&1 &", silent = false),
        ActionStep("for i in \$(seq 1 60); do docker info >/dev/null 2>&1 && break; sleep 1; done", silent = false),
    )
    is ContainerAction.DockerLogin -> listOfNotNull(
        dockerHubUsername?.let { ActionStep(dockerHubLoginCommand(it), silent = false) },
    )
    is ContainerAction.PostCloneScript -> listOf(
        ActionStep(base64WriteCommand(POST_CLONE_SCRIPT_FILE, content)),
        ActionStep("bash $POST_CLONE_SCRIPT_FILE", silent = false),
        ActionStep("rm $POST_CLONE_SCRIPT_FILE"),
    )
    is ContainerAction.Run -> listOf(ActionStep(command))
    is ContainerAction.PatchApplication -> {
        val cleanPatch = cleanPatch(patch)
        if (cleanPatch.isEmpty()) emptyList()
        else listOf(
            ActionStep(base64WriteCommand(PATCH_FILE, cleanPatch)),
            ActionStep("git apply $PATCH_FILE", mustSucceed = true),
            ActionStep("rm $PATCH_FILE"),
        )
    }
    is ContainerAction.RevertFiles ->
        if (files.isEmpty()) emptyList() else listOf(ActionStep(trackedFilesQuery(files))) + revertSteps(this)
}

fun ContainerAction.shellCommands(): List<String> = steps().map { it.command }

/** With a credential, the fetch reads it from the environment; without one it goes through the SSH agent, as before. */
private fun fetchStep(command: String, credential: GitCredentialConfig?) =
    ActionStep(command, mustSucceed = true, needsSshAgent = credential == null, gitCredential = credential)

/**
 * `git`, given [credential]'s login for its host for this one command. The helper prints the variables' values only
 * when git asks for a login (`get`), so they never reach the command line, a config file or the image. The empty
 * `credential.helper` first drops any helper the image configured, so the login is this one.
 */
internal fun git(credential: GitCredentialConfig?): String {
    if (credential == null) return "git"
    val helper = "!f() { test \"\$1\" = get || exit 0; " +
        "echo \"username=\$${credential.usernameEnv}\"; echo \"password=\$${credential.passwordEnv}\"; }; f"
    return "git -c credential.helper= -c ${shQuote("credential.https://${credential.host}.helper=$helper")}"
}

/**
 * The patch as `git apply` needs it: unchanged except for a final newline. Trailing whitespace inside lines is
 * content (a context line of a whitespace-only source line), and so is a trailing empty line (a blank context line
 * whose space was stripped); `git apply` ignores extra newlines.
 */
internal fun cleanPatch(patch: String): String =
    if (patch.isBlank()) "" else if (patch.endsWith('\n')) patch else patch + "\n"

/** Asks git which of [files] it tracks, as NUL-separated paths. */
internal fun trackedFilesQuery(files: List<String>) = "git ls-files -z -- ${files.joinToString(" ") { shQuote(it) }}"

/** Restores the tracked files and deletes the untracked ones, as git reported them when the action ran. */
internal fun revertSteps(action: ContainerAction.RevertFiles): List<ActionStep> {
    val trackedFiles = action.files.filter { it in action.trackedFiles }
    val untrackedFiles = action.files.filter { it !in action.trackedFiles }
    return listOfNotNull(
        trackedFiles.takeIf { it.isNotEmpty() }?.let { ActionStep("git restore -- ${it.joinToString(" ") { f -> shQuote(f) }}") },
        untrackedFiles.takeIf { it.isNotEmpty() }?.let { ActionStep("git clean -f -- ${it.joinToString(" ") { f -> shQuote(f) }}") },
    )
}

private fun dockerHubLoginCommand(username: String) = $$"""
    sh -lc '
      cat /run/secrets/dockerhub_token \
        | docker login -u "$$username" --password-stdin >/dev/null 2>&1 || true
    '
""".trimIndent()

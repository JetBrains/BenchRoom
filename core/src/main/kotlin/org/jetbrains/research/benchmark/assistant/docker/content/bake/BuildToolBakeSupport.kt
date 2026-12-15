package org.jetbrains.research.benchmark.assistant.docker.content.bake

import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.docker.content.BakeCredentials
import org.jetbrains.research.benchmark.assistant.docker.content.WarmUpOutcome

/**
 * What the image bake has to know about one build tool. The bake selects the handlers of the build tools a project
 * uses before the warm-up, and calls them at fixed points; everything shared lives in [prepareForCommit].
 *
 * To support a build tool, add a handler next to [GradleBakeSupport] with its resources under `resources/bake`,
 * register it in [buildToolBakeSupports], and add its test output classifier (see `docs/add_dockerfile.md`).
 */
internal interface BuildToolBakeSupport {
    val name: String

    /** Whether the project uses this build tool, from the entries of its root directory and its test commands. */
    fun recognises(rootEntries: List<String>, testCommands: List<String>): Boolean

    val buildFile: Regex

    /** Added lines of a [buildFile] that ask for a new dependency, which offline grading cannot fetch. */
    val dependencyLines: List<Regex>

    /** Path patterns, for `find -path`, of the test report directories the warm-up leaves, such as Gradle's `build/reports`. */
    val reportDirectories: List<String>

    /** Path patterns of the output directories, swept for stray JUnit XML. */
    val outputTrees: List<String>

    /** Commands that stop what this build tool may have left running; their failure is ignored. */
    val stopCommands: List<String>

    /**
     * Credential files an init script may generate in the project tree, relative to it; tracked ones are kept. The
     * scrub removes these, and [credentialFiles], for every build tool, whether the project uses it or not.
     */
    val projectCredentialFiles: List<String> get() = emptyList()

    suspend fun credentialFiles(bake: BakeSteps): List<String> = emptyList()

    /** State of processes that no longer run once the image starts again. */
    suspend fun runtimeState(bake: BakeSteps): List<String> = emptyList()

    /** Runs before the credential scrub, for example to make the build durable offline. @throws BakeFailedException */
    suspend fun beforeScrub(bake: BakeSteps) {}

    /** Runs after the credential scrub, for a file the scrub would otherwise remove. @throws BakeFailedException */
    suspend fun afterScrub(bake: BakeSteps) {}

    /*
     * The hooks below are called for the selected handlers only, unlike credentialFiles and projectCredentialFiles.
     */

    /** More environment for the init script, when [recognises] knows the tool from the test commands alone. */
    fun initScriptEnvironment(credentials: BakeCredentials): Map<String, String> = emptyMap()

    /**
     * Runs after the build tools are selected and before the warm-up; the only hook that gets the credentials, which
     * reach the container only through the environment of what it runs. @throws BakeFailedException
     */
    suspend fun beforeWarmUp(bake: BakeSteps, task: SWETask, credentials: BakeCredentials) {}

    /** Environment of every warm-up command. */
    val warmUpEnvironment: Map<String, String> get() = emptyMap()

    /**
     * How far a warm-up command of this tool that exited non-zero got, or `null` for a command it does not run, which
     * the test output classifier then judges.
     */
    fun warmUpOutcome(command: String, output: String): WarmUpOutcome? = null

    /** Looks for the credential values where this tool can leave them, after the shared leak scan. @throws BakeFailedException */
    suspend fun scanForLeakedCredentials(bake: BakeSteps, tokens: Map<String, String>) {}

    /** Runs right before the commit, after the leak scan. @throws BakeFailedException */
    suspend fun verifyBeforeCommit(bake: BakeSteps, task: SWETask) {}

    /** `docker commit --change` instructions the saved image gets. */
    val commitChanges: List<String> get() = emptyList()

    /** Credential names that must not have a value in the saved image's environment. */
    val committedImageCredentialNames: Set<String> get() = emptySet()
}

internal val buildToolBakeSupports: List<BuildToolBakeSupport> = listOf(GradleBakeSupport, MavenBakeSupport)

/** Handlers used when the project does not match a supported build tool. */
internal val fallbackBuildTools: Set<BuildToolBakeSupport> = setOf(GradleBakeSupport, MavenBakeSupport)

internal fun selectBuildTools(rootEntries: List<String>, testCommands: List<String>): Set<BuildToolBakeSupport> =
    buildToolBakeSupports.filter { it.recognises(rootEntries, testCommands) }.toSet().ifEmpty { fallbackBuildTools }

/**
 * A build tool's name as a test command spells it, so `mvnwrapper-ish` does not count as `mvn`. A word that starts
 * with `//` or `@` is a Bazel label, such as `@community//plugins/gradle:gradle-tests_test`, never the tool.
 */
internal fun commandNaming(tool: String) = Regex("""(?:^|[\s&|;(])(?!//|@)(?:[^\s&|;()]*/)?${tool}w?\b""")

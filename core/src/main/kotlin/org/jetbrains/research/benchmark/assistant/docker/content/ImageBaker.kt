package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.util.Const
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.bake.BakeFailedException
import org.jetbrains.research.benchmark.assistant.docker.content.bake.BakeSteps
import org.jetbrains.research.benchmark.assistant.docker.content.bake.buildToolBakeSupports
import org.jetbrains.research.benchmark.assistant.docker.content.bake.checkCommittedImage
import org.jetbrains.research.benchmark.assistant.docker.content.bake.detectBuildTools
import org.jetbrains.research.benchmark.assistant.docker.content.bake.prepareForCommit
import org.jetbrains.research.benchmark.assistant.docker.content.bake.prepareHarborDirectories
import org.jetbrains.research.benchmark.assistant.docker.content.bake.scanForLeakedCredentials
import org.jetbrains.research.benchmark.assistant.docker.imagesave.ImageRejectedException
import org.jetbrains.research.benchmark.assistant.docker.imagesave.ImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** Turns a task's validated Dockerfile into a saved image, in a fresh container. */
interface ImageBaker {
    suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult
}

sealed interface BakeResult {
    /** @property imageUrl `null` when images are not saved */
    data class Baked(val imageUrl: String?) : BakeResult

    data class Failed(val reason: String) : BakeResult
}

/**
 * Bakes the image: builds the validated Dockerfile, starts a container from it and runs its init script, patches the
 * entrypoint, warms the caches, and prepares the container for the commit. Before committing it, scans the container
 * for credentials the scrub missed; after, checks the committed image before it is saved.
 */
class ImageBakerImpl(
    private val imageSaver: ImageSaver,
    private val healthCheckPath: String = Const.Docker.DOCKER_HEALTH_CHECK_PATH,
    private val entrypoint: String = Const.Docker.DOCKER_INIT_SCRIPT_PATH,
    private val credentialCatalog: CredentialCatalog = Credentials.catalog,
    private val credentials: () -> BakeCredentials = credentialCatalog::resolve,
    private val readyTimeout: Duration = 5.hours,
    private val warmUpTimeout: Duration = 8.hours,
    private val testOutputClassifier: TestOutputClassifier = HeuristicTestOutputClassifier(),
) : ImageBaker {

    private val logger = LoggerFactory.create(ImageBakerImpl::class)
    override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
        if (imageSaver == NoOpImageSaver) return BakeResult.Baked(imageUrl = null)

        val instanceId = validated.task.instanceId
        val dockerfile = checkNotNull(validated.task.repository.environment?.dockerFileContent) {
            "$instanceId has no validated Dockerfile to bake"
        }
        // Read once, so that the scan looks for the values the init script got, and before anything is built or
        // started, so that a failure leaves nothing behind.
        val credentials = credentials()
        val imageTag = "image_bake-${instanceId.lowercase()}:latest"
        logger.info { "Baking $instanceId from its validated Dockerfile" }
        val build = containerService.buildImage(dockerfile, imageTag, validated.buildSecrets)
        if (build.exitCode != 0) {
            return BakeResult.Failed("Image build failed: ${build.stderr.trim().ifEmpty { build.output.trim() }}")
        }

        try {
            // The project and its user are the image's, which need not be root's.
            val image = DockerContainerService.imageConfig(imageTag)
            val workDir = image.workingDir.orEmpty().ifEmpty { return BakeResult.Failed("$imageTag sets no working directory to bake the project in") }
            val target = BakeTarget(workDir, user = image.user.orEmpty())
            return bakeIn(containerService.startBakeContainer(imageTag), validated, containerService, credentials, target)
        } finally {
            withContext(NonCancellable) { DockerContainerService.removeImage(imageTag) }
        }
    }

    private suspend fun bakeIn(
        container: DockerContainer,
        validated: DockerfileValidatedTask,
        containerService: DockerContainerService,
        credentials: BakeCredentials,
        target: BakeTarget,
    ): BakeResult {
        try {
            return bakeOutcome { bakeInContainer(container, validated, containerService, credentials, target) }
        } finally {
            withContext(NonCancellable) { container.remove() }
        }
    }

    private suspend fun bakeInContainer(
        container: DockerContainer,
        validated: DockerfileValidatedTask,
        containerService: DockerContainerService,
        credentials: BakeCredentials,
        target: BakeTarget,
    ): BakeResult {
        // Before the container's files can be read, so only from the test commands.
        val testCommands = (validated.task.tests.failToPass + validated.task.tests.passToPass).mapNotNull { it.executionCommand }
        val initScriptEnvironment = buildToolBakeSupports.filter { it.recognises(emptyList(), testCommands) }
            .fold(credentials.asEnvironment()) { environment, tool -> environment + tool.initScriptEnvironment(credentials) }
        containerService.startEntrypoint(container, entrypoint, initScriptEnvironment)
        val markerExists = suspend {
            containerService.runScriptInContainer(container, "test -f '$healthCheckPath'", shell = DockerContainerService.Shell.STDIN).exitCode == 0
        }
        if (!awaitReady(markerExists, readyTimeout)) {
            throw BakeFailedException("Timed out after $readyTimeout waiting for $healthCheckPath")
        }
        runEntrypointPatch(container, containerService, packageInstallsNonFatalScript(entrypoint), "Making the package installs non-fatal failed")

        val bake = BakeSteps.start(container, containerService, target.workDir)
        val buildTools = detectBuildTools(bake, validated.task)
        for (tool in buildTools) tool.beforeWarmUp(bake, validated.task, credentials)
        val fatal = warmUp(
            container, containerService, validated.task.tests, target.workDir, warmUpTimeout, testOutputClassifier,
            env = buildTools.fold(emptyMap()) { environment, tool -> environment + tool.warmUpEnvironment },
            toolOutcome = { command, output -> buildTools.firstNotNullOfOrNull { it.warmUpOutcome(command, output) } },
        ).filter { warmUpVerdict(it.outcome).failsBake }
        if (fatal.isNotEmpty()) {
            throw BakeFailedException(
                "Warm-up could not run: ${fatal.size} command(s) failed before any test executed, so this image " +
                    "would be useless: " + fatal.joinToString("; ") { "${it.outcome.name} ${it.command}" }
            )
        }

        prepareForCommit(bake, validated.task, buildTools, validated.isDockerInDocker, healthCheckPath)
        scanForLeakedCredentials(bake, credentials.secrets(), buildTools)
        for (tool in buildTools) tool.verifyBeforeCommit(bake, validated.task)
        prepareHarborDirectories(bake)
        val credentialNames = credentialCatalog.allNames + buildTools.flatMap { it.committedImageCredentialNames }
        return BakeResult.Baked(
            imageSaver.save(
                container.id,
                validated.task.instanceId.lowercase(),
                containerService,
                check = { image -> checkCommittedImage(image, credentialNames, expectedUser = target.user) },
                changes = buildTools.flatMap { it.commitChanges },
            )
        )
    }

    /** @throws BakeFailedException with [failure] and why the patch failed */
    private suspend fun runEntrypointPatch(
        container: DockerContainer,
        containerService: DockerContainerService,
        script: String,
        failure: String,
    ) {
        val result = withContext(Dispatchers.IO) {
            // As root: the init script is root's, also in an image whose user isn't root.
            withTimeoutOrNull(ENTRYPOINT_PATCH_TIMEOUT) { containerService.runScriptInContainer(container, script, shell = DockerContainerService.Shell.STDIN, user = "root") }
        } ?: throw BakeFailedException("$failure: timed out after $ENTRYPOINT_PATCH_TIMEOUT")
        result.output.trim().lines().forEach { logger.info { it } }
        if (result.exitCode != 0) throw BakeFailedException("$failure: exit code ${result.exitCode}: ${result.output.trim()}")
    }

    /** Where the image keeps its project, and its user, empty for root. */
    private data class BakeTarget(val workDir: String, val user: String)

    private companion object {
        val ENTRYPOINT_PATCH_TIMEOUT = 30.seconds
    }
}

/**
 * The result of [bake], where a failure that only means the image cannot be saved is [BakeResult.Failed]. Anything
 * else, a failed `check` or a cancellation, leaves the bake.
 */
internal suspend fun bakeOutcome(bake: suspend () -> BakeResult): BakeResult = try {
    bake()
} catch (failed: BakeFailedException) {
    BakeResult.Failed(failed.message.orEmpty())
} catch (rejected: ImageRejectedException) {
    BakeResult.Failed(rejected.message.orEmpty())
}

/**
 * Runs [probe] every [pollInterval] until it succeeds or [timeout] passes. Each probe may take
 * [probeTimeout] at most and counts as "not ready" when it takes longer, so one stalled probe cannot hold up the
 * next ones.
 */
internal suspend fun awaitReady(
    probe: suspend () -> Boolean,
    timeout: Duration,
    pollInterval: Duration = 15.seconds,
    probeTimeout: Duration = 10.seconds,
): Boolean = withContext(Dispatchers.IO) {
    withTimeoutOrNull(timeout) {
        while (withTimeoutOrNull(probeTimeout) { probe() } != true) delay(pollInterval)
    } != null
}

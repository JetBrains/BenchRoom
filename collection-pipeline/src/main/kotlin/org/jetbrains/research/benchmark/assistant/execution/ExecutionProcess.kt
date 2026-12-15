package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.agent.micro.AITestSuitePathExtractor
import org.jetbrains.research.benchmark.assistant.agent.micro.docker.DockerContentRepairer
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentImpl
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier.FallbackTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier.getTestOutputClassifierCompositeJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingMethod
import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.config.build
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.ContainerValidator
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManager
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManagerImpl
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBaker
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBakerImpl
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.housekeeping.CacheHousekeeping
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.TaskValidationOutcome
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifierWithFallback
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

val logger = LoggerFactory.createFileLogger()

private val DELAY_INTERVAL = 1.seconds

data class TaskExecutionValidationResult(
    val taskId: String,
    val success: Boolean,
    val errorMessage: String? = null
)

suspend fun executionProcess(
    validationStageConfig: ValidationStageConfig,
    storage: ValidationStorage,
    memoryStorage: ExecutionValidationMemoryStorage,
    searchProcessIsFinished: () -> Boolean,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    executor: PromptExecutor,
) = executionProcess(
    validationStageConfig = validationStageConfig,
    storage = storage,
    memoryStorage = memoryStorage,
    searchProcessIsFinished = searchProcessIsFinished,
    onValidationComplete = onValidationComplete,
    statsCollector = statsCollector,
    newExecutionValidator = {
        buildExecutionValidator(
            executor = executor,
            validationStageConfig = validationStageConfig,
            containerService = DockerContainerService(),
            memory = memoryStorage,
        )
    },
    newDockerContentManager = { buildDockerContentManager(executor = executor, validationStageConfig = validationStageConfig) },
    newImageBaker = { ImageBakerImpl(validationStageConfig.executionValidation.imageSaver.build()) },
)

/** [executionProcess] with the validators given, so that a test can replace the LLM's part and keep the rest. */
internal suspend fun executionProcess(
    validationStageConfig: ValidationStageConfig,
    storage: ValidationStorage,
    memoryStorage: ExecutionValidationMemoryStorage,
    searchProcessIsFinished: () -> Boolean,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    newExecutionValidator: () -> ExecutionValidator,
    newDockerContentManager: () -> DockerContentManager,
    newImageBaker: () -> ImageBaker,
) {
    // A wrong housekeeping config fails the run here, before any task is claimed
    val housekeeping = CacheHousekeeping.create(
        config = validationStageConfig.executionValidation.cacheHousekeeping,
        docker = validationStageConfig.docker,
        baseDir = Path.of(""),
    )
    // Built here, not per claim: the bake stage would count a wrong image saving setup as one task's failed attempt
    val imageBaker = newImageBaker()
    runValidationStages(
        validationStageConfig = validationStageConfig,
        storage = storage,
        memoryStorage = memoryStorage,
        searchProcessIsFinished = searchProcessIsFinished,
        onValidationComplete = onValidationComplete,
        statsCollector = statsCollector,
        newExecutionValidator = newExecutionValidator,
        newDockerContentManager = newDockerContentManager,
        newImageBaker = { imageBaker },
        beforeNextTask = { housekeeping?.beforeTask() },
    )
}

/**
 * Validates one task at a time: the image bake's queue is emptied before Dockerfile validation claims a task, and
 * Dockerfile validation's before execution validation claims the next one, so a task goes through every stage before
 * the next one starts, and only one dockerised project runs at once. A restart that finds tasks already queued for a
 * later stage finishes them first.
 */
internal suspend fun runValidationStages(
    validationStageConfig: ValidationStageConfig,
    storage: ValidationStorage,
    memoryStorage: ExecutionValidationMemoryStorage,
    searchProcessIsFinished: () -> Boolean,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    newExecutionValidator: () -> ExecutionValidator,
    newDockerContentManager: () -> DockerContentManager,
    newImageBaker: () -> ImageBaker,
    newContainerService: () -> DockerContainerService = { DockerContainerService() },
    timeSource: TimeSource = TimeSource.Monotonic,
    // Cache housekeeping; it throws to stop the run when the disk cannot be kept within its limits
    beforeNextTask: suspend () -> Unit = {},
) {
    val laterStages = LaterStageWork.of(validationStageConfig)
    var numOfProcessedItems = 0
    // Before any stage claims anything (a restart may resume a later stage first) and after each task that ran in a
    // container, not again while the queues stay empty
    beforeNextTask()
    var housekeepingDue = false
    while (true) {
        // Read the flag before claiming, so a task queued just before the search finished isn't missed.
        val searchFinished = searchProcessIsFinished()
        val bakedImage = imageBakeStep(
            storage = storage,
            memory = memoryStorage,
            onValidationComplete = onValidationComplete,
            statsCollector = statsCollector,
            newImageBaker = newImageBaker,
            newContainerService = newContainerService,
            timeSource = timeSource,
        )
        if (bakedImage) {
            // Now, not before the next execution validation: a bake-only run claims nothing but bakes
            beforeNextTask()
            housekeepingDue = false
            continue
        }

        val validatedDockerfile = dockerfileValidationStep(
            storage = storage,
            onValidationComplete = onValidationComplete,
            statsCollector = statsCollector,
            newDockerContentManager = newDockerContentManager,
            newContainerService = newContainerService,
            timeSource = timeSource,
            laterStages = laterStages,
        )
        if (validatedDockerfile) {
            housekeepingDue = true
            continue
        }

        // Checked only once the later stages' queues are empty, so the tasks already handed to them still finish.
        if (numOfProcessedItems >= validationStageConfig.params.maxTasksToValidate) break
        if (housekeepingDue) {
            beforeNextTask()
            housekeepingDue = false
        }
        val step = executionValidationStep(
            storage = storage,
            memory = memoryStorage,
            executionValidationConfig = validationStageConfig.executionValidation,
            reuseAcceptedTasks = validationStageConfig.params.reuseExistingTasks,
            onValidationComplete = onValidationComplete,
            statsCollector = statsCollector,
            newExecutionValidator = newExecutionValidator,
            timeSource = timeSource,
            laterStages = laterStages,
        )
        if (step != ExecutionStep.NO_TASK) {
            numOfProcessedItems++
            // A remembered task wrote nothing to the disk: measuring it again would only cost time
            if (step == ExecutionStep.RAN) housekeepingDue = true
            continue
        }

        if (searchFinished) break
        delay(DELAY_INTERVAL)
    }
}

/**
 * Whether the Dockerfile and image bake stages do their work, which a preset can turn off. Its tasks still pass through
 * both stages, as the bake is the only one that writes the dataset; this only decides what the stages log.
 */
internal data class LaterStageWork(val validatesDockerfiles: Boolean = true, val bakesImages: Boolean = true) {
    companion object {
        fun of(config: ValidationStageConfig) = LaterStageWork(
            validatesDockerfiles = !config.docker.skipContainerValidation,
            bakesImages = config.executionValidation.imageSaver.method != ImageSavingMethod.NONE,
        )
    }
}

/**
 * Reports the outcomes a stage collected while it held a claim, once the claim is settled. A callback that fails
 * then cannot put a task that is already stored as done back into the queue.
 */
internal suspend fun reportCompletions(
    completions: List<TaskExecutionValidationResult>,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
) = completions.forEach { onValidationComplete(it) }

/**
 * Runs [process] for a task this worker claimed for [stage]. If it fails or the worker is cancelled, the task goes back
 * without spending a try: a storage outage is no reason to pay for validating it again, so the error is rethrown to
 * stop the run instead of retrying.
 */
internal suspend fun processClaimed(storage: ValidationStorage, stage: ValidationStage, instanceId: String, process: suspend () -> Unit) {
    try {
        process()
    } catch (e: Throwable) {
        // The worker is usually being cancelled here, which would otherwise abort the write itself.
        withContext(NonCancellable) {
            try {
                storage.putBack(stage, instanceId)
                logger.info { "Returned $instanceId to the queue" }
            } catch (writeFailure: Exception) {
                logger.error { "Could not return $instanceId to the queue, it stays RUNNING: ${writeFailure.message}" }
            }
        }
        throw e
    }
}

/**
 * Puts the task back for another try at [stage], or rejects it after its last one. Only the last try reports an
 * outcome, so a task that recovers on a retry is counted once, as accepted.
 */
internal suspend fun retryOrFail(
    storage: ValidationStorage,
    stage: ValidationStage,
    instanceId: String,
    attempt: Int,
    reason: RejectionReason,
    elapsedMs: Long,
    statsCollector: ExecutionStatsCollector,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
) {
    if (!storage.recordFailedAttempt(stage, instanceId, attempt)) {
        statsCollector.recordElapsed(stage, elapsedMs)
        return
    }
    statsCollector.recordValidation(instanceId, stage, elapsedMs, TaskValidationOutcome.Rejected(reason))
    onValidationComplete(
        TaskExecutionValidationResult(taskId = instanceId, success = false, errorMessage = reason.comments)
    )
}

private fun testOutputClassifier(
    handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
) = TestOutputClassifierWithFallback(
    default = HeuristicTestOutputClassifier(),
    fallback = FallbackTestOutputClassifier(
        getTestOutputClassifierCompositeJudge(handler, executor)
    )
)

fun buildExecutionValidator(
    handler: EventHandlerConfig.() -> Unit = CustomEventHandler.create(),
    executor: PromptExecutor,
    validationStageConfig: ValidationStageConfig,
    containerService: DockerContainerService,
    memory: ExecutionValidationMemoryStorage,
) = ExecutionValidator(
    dockerConfig = validationStageConfig.docker,
    containerService = containerService,
    executionValidationConfig = validationStageConfig.executionValidation,
    memory = memory,
    executionValidationAgent = ExecutionValidationAgentImpl(
        handler = handler,
        executor = executor,
        testSuitePathExtractor = AITestSuitePathExtractor(handler, executor),
        testOutputClassifier = testOutputClassifier(handler, executor),
        validationStrategy = validationStageConfig.executionValidation.validationStrategy,
        bazelTestlogs = validationStageConfig.docker.bazelTestlogs,
    ),
)

fun buildDockerContentManager(
    handler: EventHandlerConfig.() -> Unit = CustomEventHandler.create(),
    executor: PromptExecutor,
    validationStageConfig: ValidationStageConfig,
): DockerContentManager = DockerContentManagerImpl(
    validator = ContainerValidator(testOutputClassifier = testOutputClassifier(handler, executor)),
    repairer = DockerContentRepairer(
        executor = executor,
        handler = handler,
        maxRepairAttempts = validationStageConfig.executionValidation.maxRepairAttempts
    ),
    skipValidation = validationStageConfig.docker.skipContainerValidation,
)

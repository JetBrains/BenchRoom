package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.AIPatchClassifier
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.TaskGeneratorImpl
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

class TaskInstanceFromPRStage(
    val vcs: VersionControlServices,
    val fetchVersion: Boolean,
    storage: SearchStorage,
    validationStorage: ValidationStorage,
    statsCollector: SearchStatsCollector,
    private val executor: PromptExecutor,
): SearchStage<PullRequest, SWETaskBuilder>(storage, statsCollector) {
    override val inputSlot: StageDataSlot? = StageDataSlot.PRS
    override val inputItemSerializer: KSerializer<PullRequest> = PullRequest.serializer()
    override val output = FoundTasksOutput(validationStorage)
    override suspend fun process(pullRequest: PullRequest?): ProcessResult<SWETaskBuilder> {
        require(pullRequest != null) { "pullRequest should be present so that we can generate task instances." }
        logger.info { "Generating task instances for PR ${pullRequest.url}" }
        try {
            // each time initiate a new
            val taskGenerator = TaskGeneratorImpl(
                taskBuilderFactory = SWETaskBuilder.factory,
                vcs = vcs,
                patchClassifier = AIPatchClassifier(CustomEventHandler.create(), executor),
                fetchVersion = fetchVersion
            )
            val taskBuilder = taskGenerator.generateTaskFrom(pullRequest)
            logger.info { "Finished generating task instances for PR ${pullRequest.url}" }
            return ProcessResult(listOf(taskBuilder), null)
        } catch (ex: Exception) {
            logger.error { "Failed to generate task instances for PR ${pullRequest.url}: ${ex.message}" }
            throw ex
        }
    }
}

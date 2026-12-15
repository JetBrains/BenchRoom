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
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit

class TaskInstanceFromCommitStage(
    val vcs: VersionControlServices,
    val fetchVersion: Boolean,
    storage: SearchStorage,
    validationStorage: ValidationStorage,
    statsCollector: SearchStatsCollector,
    private val executor: PromptExecutor,
): SearchStage<Commit, SWETaskBuilder>(storage, statsCollector) {
    override val inputSlot: StageDataSlot? = StageDataSlot.COMMITS
    override val inputItemSerializer: KSerializer<Commit> = Commit.serializer()
    override val output = FoundTasksOutput(validationStorage)
    override suspend fun process(commit: Commit?): ProcessResult<SWETaskBuilder> {
        require(commit != null) { "commit should be present so that we can generate task instances." }
        logger.info { "Generating task instance for commit ${commit.sha} in ${commit.repoOwner}/${commit.repoName}" }
        try {
            // each time initiate a new
            val taskGenerator = TaskGeneratorImpl(
                taskBuilderFactory = SWETaskBuilder.factory,
                vcs = vcs,
                patchClassifier = AIPatchClassifier(CustomEventHandler.create(), executor),
                fetchVersion = fetchVersion
            )
            val taskBuilder = taskGenerator.generateTaskFrom(commit)
            logger.info { "Finished generating task instance for commit ${commit.sha} in ${commit.repoOwner}/${commit.repoName}" }
            return ProcessResult(listOf(taskBuilder), null)
        } catch (ex: Exception) {
            logger.error { "Failed to generate task instances for commit ${commit.sha} in ${commit.repoOwner}/${commit.repoName}" }
            throw ex
        }
    }
}

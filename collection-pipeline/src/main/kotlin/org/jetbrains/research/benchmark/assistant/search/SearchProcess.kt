package org.jetbrains.research.benchmark.assistant.search

import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchvalidator.getPatchValidatorCompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.productioncodedetector.getProductionCodeDetectorCompositeJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CodeChangeType
import org.jetbrains.research.benchmark.assistant.config.CommitFilterDependencyContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CommitSearchConfig
import org.jetbrains.research.benchmark.assistant.config.FilterDependencyContext
import org.jetbrains.research.benchmark.assistant.config.SearchStageConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.PRSearchConfig
import org.jetbrains.research.benchmark.assistant.config.RepoFilterDependencyContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RepoSearchConfig
import org.jetbrains.research.benchmark.assistant.config.buildCommitFilters
import org.jetbrains.research.benchmark.assistant.config.buildPRFilters
import org.jetbrains.research.benchmark.assistant.config.buildRepoFilters
import org.jetbrains.research.benchmark.assistant.config.fromConfig
import org.jetbrains.research.benchmark.assistant.search.stage.CommitSearchStage
import org.jetbrains.research.benchmark.assistant.search.stage.PRSearchStage
import org.jetbrains.research.benchmark.assistant.search.stage.RepoSearchStage
import org.jetbrains.research.benchmark.assistant.search.stage.SearchStage
import org.jetbrains.research.benchmark.assistant.search.stage.SpecificCommitSearchStage
import org.jetbrains.research.benchmark.assistant.search.stage.SpecificPRSearchStage
import org.jetbrains.research.benchmark.assistant.search.stage.SpecificReposFetchStage
import org.jetbrains.research.benchmark.assistant.search.stage.TaskInstanceFromCommitStage
import org.jetbrains.research.benchmark.assistant.search.stage.TaskInstanceFromPRStage
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.vcs.VersionControlServices

suspend fun searchProcess(
    searchStageConfig: SearchStageConfig,
    storage: SearchStorage,
    validationStorage: ValidationStorage,
    statsCollector: SearchStatsCollector,
    executor: PromptExecutor,
) {
    val vcs = VersionControlServices.fromConfig(searchStageConfig.main)

    val repoSearchStage = createRepoSearchStage(searchStageConfig, vcs, storage, statsCollector, executor)
    val (codeChangeSearchStage, taskInstanceSearchStage) =
        createCodeChangeAndTaskStages(searchStageConfig, vcs, storage, validationStorage, statsCollector, executor)

    if (repoSearchStage is SpecificReposFetchStage) {
        specifiedReposSearchProcess(codeChangeSearchStage, taskInstanceSearchStage, repoSearchStage)
    } else {
        standardSearchProcess(
            maxCodeChangesToFind = searchStageConfig.params.maxTasksToFind,
            repoSearchStage = repoSearchStage,
            codeChangeSearchStage = codeChangeSearchStage,
            taskInstanceSearchStage = taskInstanceSearchStage
        )
    }
}

/**
 * Executes a specified repository search process, coordinating multiple search stages.
 *
 * This method is responsible for managing the execution flow of three search stages:
 * 1. The repository search stage.
 * 2. The code change search stage.
 * 3. The task instance search stage.
 *
 * It begins by checking if any pending outputs exist in the repository or code change search stages.
 * If no pending outputs are found, the repository search stage is executed to collect new repositories.
 * The method then enters a loop to sequentially handle pending tasks in the code change and task instance search stages
 * until no further pending tasks are detected.
 *
 * @param codeChangeSearchStage Represents the search stage for code changes. This stage is triggered when there are
 * pending outputs related to code changes, and it processes them accordingly.
 * @param taskInstanceSearchStage Represents the search stage for task instances. This stage is triggered when there are
 * pending outputs related to task instances, and it processes them accordingly.
 * @param repoSearchStage Represents the search stage for repositories. This stage collects repository data when there are
 * no pending outputs in the repository or code change search stages.
 */
private suspend fun specifiedReposSearchProcess(
    codeChangeSearchStage: SearchStage<*, *>,
    taskInstanceSearchStage: SearchStage<*, *>,
    repoSearchStage: SearchStage<*, *>,
) {
    val anyPendingCodeChangeOrRepository = (
            repoSearchStage.countPendingOutputs() > 0 ||
            codeChangeSearchStage.countPendingOutputs() > 0
            )
    // we have no pending outputs so we should collect new repositories
    if (!anyPendingCodeChangeOrRepository) {
        repoSearchStage.run()
    }

    while (true) {
        val pendingTaskInstanceCreationTask = codeChangeSearchStage.countPendingOutputs() > 0
        if (pendingTaskInstanceCreationTask) {
            taskInstanceSearchStage.run()
            continue
        }

        val pendingCodeChangeSearchTask = repoSearchStage.countPendingOutputs() > 0
        if (pendingCodeChangeSearchTask) {
            codeChangeSearchStage.run()
            continue
        }
        break
    }
}

private suspend fun standardSearchProcess(
    maxCodeChangesToFind: Int,
    codeChangeSearchStage: SearchStage<*, *>,
    taskInstanceSearchStage: SearchStage<*, *>,
    repoSearchStage: SearchStage<*, *>,
) {
    var collectedRepositories = 0
    var collectedCodeChanges = 0
    while (true) {
        // we need to start from the last stage to ensure all previous processed items are ready for the execution validation process
        // Task instance creation from PRs

        val thereArePendingCodeChanges = codeChangeSearchStage.countPendingOutputs() > 0
        if (thereArePendingCodeChanges) {
            taskInstanceSearchStage.run() // then generate task instances for them
            continue
        }

        val pendingRepositories = repoSearchStage.countPendingOutputs()
        val thereArePendingRepositories = pendingRepositories > 0
        val needMoreCodeChanges = (taskInstanceSearchStage.countPendingOutputs() + collectedCodeChanges) < maxCodeChangesToFind
        if (thereArePendingRepositories && needMoreCodeChanges) {
            collectedCodeChanges += codeChangeSearchStage.run() // then find more PRs in these repositories
            continue
        }

        val pendingCodeChanges = taskInstanceSearchStage.countPendingOutputs()
        val notEnoughCodeChangesInAlreadyFoundRepositories = (pendingCodeChanges + collectedCodeChanges) < maxCodeChangesToFind
        if (notEnoughCodeChangesInAlreadyFoundRepositories) {
            collectedRepositories += repoSearchStage.run() // then find more repositories
        } else {
            break
        }
    }
}

private fun createRepoSearchStage(
    searchStageConfig: SearchStageConfig,
    vcs: VersionControlServices,
    storage: SearchStorage,
    statsCollector: SearchStatsCollector,
    executor: PromptExecutor,
): SearchStage<*, *> {
    val mainConfig = searchStageConfig.main
    return when (val repoSearchConfig = searchStageConfig.repoSearch) {
        is RepoSearchConfig.SpecificRepositories -> SpecificReposFetchStage(
            storage = storage,
            repositories = repoSearchConfig.repositories,
            repoService = vcs.repoService,
            statsCollector = statsCollector,
        )
        is RepoSearchConfig.Search -> RepoSearchStage(
            searchService = vcs.searchService,
            filters = repoSearchConfig.buildRepoFilters(
                RepoFilterDependencyContext(
                    vcs = vcs,
                    cutoffDate = mainConfig.cutOffDate,
                    productionCodeDetector = getProductionCodeDetectorCompositeJudge(
                        CustomEventHandler.create(),
                        executor
                    )
                )
            ),
            storage = storage,
            statsCollector = statsCollector,
        )
    }
}


private fun createCodeChangeAndTaskStages(
    searchStageConfig: SearchStageConfig,
    vcs: VersionControlServices,
    storage: SearchStorage,
    validationStorage: ValidationStorage,
    statsCollector: SearchStatsCollector,
    executor: PromptExecutor,
): Pair<SearchStage<*, *>, SearchStage<*, *>> {
    val patchValidator = getPatchValidatorCompositeJudge(CustomEventHandler.create(), executor)
    val mainConfig = searchStageConfig.main
    val taskGenerationConfig = searchStageConfig.taskGeneration

    return when (mainConfig.codeChangeType) {
        CodeChangeType.PR -> Pair(
            createPRSearchStage(searchStageConfig, vcs, patchValidator, storage, validationStorage, statsCollector, executor),
            TaskInstanceFromPRStage(
                vcs = vcs,
                fetchVersion = taskGenerationConfig.fetchVersion,
                storage = storage,
                validationStorage = validationStorage,
                statsCollector = statsCollector,
                executor = executor,
            )
        )
        CodeChangeType.COMMIT -> Pair(
            createCommitSearchStage(searchStageConfig, vcs, patchValidator, storage, validationStorage, statsCollector, executor),
            TaskInstanceFromCommitStage(
                vcs = vcs,
                fetchVersion = taskGenerationConfig.fetchVersion,
                storage = storage,
                validationStorage = validationStorage,
                statsCollector = statsCollector,
                executor = executor,
            )
        )
    }
}

private fun createPRSearchStage(
    searchStageConfig: SearchStageConfig,
    vcs: VersionControlServices,
    patchValidator: AIJudge<String, Boolean>,
    storage: SearchStorage,
    dataset: DatasetMembership,
    statsCollector: SearchStatsCollector,
    executor: PromptExecutor,
): SearchStage<*, *> {
    val mainConfig = searchStageConfig.main
    return when (val prSearchConfig = searchStageConfig.prSearch) {
        is PRSearchConfig.SpecificPRs -> SpecificPRSearchStage(
            prService = vcs.prService,
            prNumbers = prSearchConfig.prNumbers,
            storage = storage,
            dataset = dataset,
            statsCollector = statsCollector,
        )
        is PRSearchConfig.Search -> PRSearchStage(
            repoService = vcs.repoService,
            storage = storage,
            filters = prSearchConfig.buildPRFilters(
                FilterDependencyContext(
                    vcs = vcs,
                    patchValidator = patchValidator,
                    dataset = dataset,
                    promptExecutor = executor,
                )
            ),
            cutOffDate = mainConfig.cutOffDate,
            maximumNumberOfPRsToFind = searchStageConfig.params.maxTasksToFind,
            statsCollector = statsCollector,
        )
    }
}

private fun createCommitSearchStage(
    searchStageConfig: SearchStageConfig,
    vcs: VersionControlServices,
    patchValidator: AIJudge<String, Boolean>,
    storage: SearchStorage,
    dataset: DatasetMembership,
    statsCollector: SearchStatsCollector,
    executor: PromptExecutor,
): SearchStage<*, *> {
    val mainConfig = searchStageConfig.main
    return when (val commitSearchConfig = searchStageConfig.commitSearch) {
        is CommitSearchConfig.SpecificCommits -> SpecificCommitSearchStage(
            commitService = vcs.commitService,
            commitHashes = commitSearchConfig.commitHashes,
            storage = storage,
            dataset = dataset,
            statsCollector = statsCollector,
        )
        is CommitSearchConfig.Search -> CommitSearchStage(
            repoService = vcs.repoService,
            storage = storage,
            filters = commitSearchConfig.buildCommitFilters(
                CommitFilterDependencyContext(
                    vcs = vcs,
                    patchValidator = patchValidator,
                    dataset = dataset,
                    promptExecutor = executor,
                )
            ),
            cutOffDate = mainConfig.cutOffDate,
            maximumNumberOfCommitsToFind = searchStageConfig.params.maxTasksToFind,
            statsCollector = statsCollector,
        )
    }
}

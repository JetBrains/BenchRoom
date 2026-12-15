package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState

object PipelineRunsTable : Table("pipeline_runs") {
    val id = text("id")
    val ownerId = text("owner_id")
        .references(UsersTable.id, ReferenceOption.NO_ACTION, ReferenceOption.NO_ACTION, "pipeline_runs_owner_id_fkey")
        .index("pipeline_runs_owner_idx")
    val runType = text("run_type").check("pipeline_runs_run_type_check") { type ->
        type inList RunType.entries.map { it.name }
    }
    val maxTasksToFind = integer("max_tasks_to_find").nullable()
    val maxTasksToValidate = integer("max_tasks_to_validate").nullable()
    val maxParallelTeamCityBuilds = integer("max_parallel_team_city_builds").nullable()
    val collectionId = text("collection_id").references(CollectionsTable.id)
    // The immutable config snapshot this run consumes; copied from a preset when the run is launched.
    val configId = text("config_id").references(ConfigsTable.id)

    val specificCommitHashes = jsonArray("specific_commit_hashes").nullable()
    val specificPrNumbers = jsonType<List<Int>>("specific_pr_numbers").nullable()
    val specificRepoIdentifiers = jsonArray("specific_repo_identifiers").nullable()
    val reuseExistingTasks = bool("reuse_existing_tasks").default(true)

    // False for runs that predate task_instances.search_run_id, whose found tasks are not recorded.
    val tracksFoundTasks = bool("tracks_found_tasks").default(false)

    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object ValidationBatchesTable : Table("validation_batches") {
    val id = text("id")
    val pipelineRunId = text("pipeline_run_id").references(PipelineRunsTable.id)
    val batchIndex = integer("batch_index")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    override val primaryKey = PrimaryKey(id)
}

object BuildsTable : Table("builds") {
    val id = text("id")
    val buildConfigId = text("build_config_id")
    val pipelineRunId = text("pipeline_run_id").references(PipelineRunsTable.id)
    val validationBatchId = text("validation_batch_id").references(ValidationBatchesTable.id).nullable()
    val status = text("status")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")
    val errorMessage = text("error_message").nullable()

    init {
        check("builds_status_check") {
            status inList BuildState.entries.map { it.name }
        }
    }

    override val primaryKey = PrimaryKey(id)
}

package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import kotlinx.serialization.json.JsonElement
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy


/**
 * The results of every accepted validation, one row per task instance and the strategy it was
 * validated with, owned by no one and tied to no collection: a copy taken when the task was accepted,
 * which later changes to that collection's task do not touch. A run reusing existing tasks copies
 * them into its own collection's task. The latest acceptance replaces the row; a rejection leaves it.
 */
object ValidatedTasksTable : Table("validated_tasks") {
    val taskInstanceId = text("task_instance_id")
    val validationStrategy = text("validation_strategy")
        .check("validated_tasks_validation_strategy_check") { strategy ->
            strategy inList ValidationStrategy.entries.map { it.name }
        }
    val failToPassTestSuitesJson = jsonType<List<TestSuite>>("fail_to_pass_test_suites")
    val passToPassTestSuitesJson = jsonType<List<TestSuite>>("pass_to_pass_test_suites")
    val dockerFileContent = text("dockerfile_content")
    val imageUrl = text("image_url").nullable()
    val postCloneScript = text("post_clone_script").nullable()
    val postCloneScriptName = text("post_clone_script_name").nullable()
    // What execution validation found besides the tests, which the image bake of a reused task reads. All three are
    // null for an acceptance saved before V27 that no report was found for. The orchestrator reads neither the
    // actions nor the base image, so it keeps them as the pipeline wrote them.
    val actions = jsonType<List<JsonElement>>("actions").nullable()
    val baseImage = jsonType<JsonElement>("base_image").nullable()
    val setupCommands = jsonType<Map<String, List<String>>>("setup_commands").nullable()
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    override val primaryKey = PrimaryKey(taskInstanceId, validationStrategy)
}

/**
 * One row per repository (the `owner/repo` [RepositoriesTable] key) holding the setup commands that
 * got the environment working. Every task in a repo reads these as a hint; the latest accepted
 * attempt overwrites them, so the cache self-heals when a previously-stored hint stops working.
 */
object ProjectSetupCommandsTable : Table("project_setup_commands") {
    val repo = text("repo").references(RepositoriesTable.repo)
    val setupCommands = jsonType<Map<String, List<String>>>("setup_commands")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    override val primaryKey = PrimaryKey(repo)
}

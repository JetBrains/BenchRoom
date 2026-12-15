package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import kotlinx.serialization.json.JsonElement
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

object RepositoriesTable : Table("repositories") {
    val repo = text("repo")
    val httpUrl = text("http_url").nullable()
    val sshUrl = text("ssh_url").nullable()

    override val primaryKey = PrimaryKey(repo)
}

object PullRequestsTable : Table("pull_requests") {
    val id = text("id")
    val repo = text("repo").references(RepositoriesTable.repo)
    val number = integer("number")
    val url = text("url")

    init {
        uniqueIndex("pull_requests_repo_number_uniq", repo, number)
    }

    override val primaryKey = PrimaryKey(id)
}

object CommitsTable : Table("commits") {
    val id = text("id")
    val repo = text("repo").references(RepositoriesTable.repo)
    val sha = text("sha")

    init {
        uniqueIndex("commits_repo_sha_uniq", repo, sha)
    }

    override val primaryKey = PrimaryKey(id)
}

/**
 * A task as one collection holds it: what search generated for it, how far validating it got, and
 * what that produced. Another collection holding the same task has its own row and its own data;
 * an accepted validation is shared through [ValidatedTasksTable] instead.
 */
object TaskInstancesTable : Table("task_instances") {
    val id = text("id")
    val taskInstanceId = text("task_instance_id")
    val collectionId = text("collection_id").references(CollectionsTable.id)
    val teamCityBuildId = text("team_city_build_id").references(BuildsTable.id).nullable()
    val batchId = text("batch_id").references(ValidationBatchesTable.id).nullable()
    // Set once on upload and never changed: batchId is reassigned by validation, so it cannot say who found the task.
    val searchRunId = text("search_run_id").references(PipelineRunsTable.id).nullable()
        .index("task_instances_search_run_idx")

    val repo = text("repo").references(RepositoriesTable.repo)

    val commitId = text("commit_id").references(CommitsTable.id).nullable()
    val pullRequestId = text("pull_request_id").references(PullRequestsTable.id).nullable()

    val status = text("status").check { status ->
        status inList TaskStatus.entries.map { it.name }
    }
    val attempt = integer("attempt").default(0)
    val validationStrategy = text("validation_strategy").nullable()
        .check("task_instances_validation_strategy_check") { strategy ->
            strategy inList ValidationStrategy.entries.map { it.name }
        }
    val issueNumbers = jsonArray("issue_numbers").nullable()
    val changeId = text("change_id")
    val isCommit = bool("is_commit")
    val baseCommitId = text("base_commit_id").references(CommitsTable.id)
    val codePatch = text("code_patch")
    val testPatch = text("test_patch").nullable()
    val problemStatement = text("problem_statement").nullable()
    val hintsText = text("hints_text").nullable()
    val failToPassTestSuitesJson = jsonType<List<TestSuite>>("fail_to_pass_test_suites").nullable()
    val passToPassTestSuitesJson = jsonType<List<TestSuite>>("pass_to_pass_test_suites").nullable()
    val dockerFileContent = text("dockerfile_content").nullable()
    val imageUrl = text("image_url").nullable()
    val postCloneScript = text("post_clone_script").nullable()
    val postCloneScriptName = text("post_clone_script_name").nullable()
    val executionValidationReport = jsonType<JsonElement>("execution_validation_report").nullable()
    val version = text("version").nullable()
    val repoUrl = text("repo_url").nullable()
    val tags = jsonArray("tags").nullable()
    val codeChangeCreatedAt = timestamp("code_change_created_at")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    init {
        check("task_instances_commit_or_pr_check") {
            (commitId.isNull() and pullRequestId.isNotNull()) or
                    (commitId.isNotNull() and pullRequestId.isNull())
        }

        uniqueIndex("task_instances_collection_task_uniq", collectionId, taskInstanceId)
    }
}

object IssuesTable : Table("issues") {
    val repo = text("repo").references(RepositoriesTable.repo)
    val number = integer("number")

    override val primaryKey = PrimaryKey(repo, number)
}

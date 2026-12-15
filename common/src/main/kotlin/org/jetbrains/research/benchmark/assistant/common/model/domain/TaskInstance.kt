package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

@Serializable
data class TaskInstance(
    @SerialName("instance_id")
    val instanceId: String,
    val status: TaskStatus,
    @SerialName("change_id")
    val changeId: String,
    val repo: String,
    @SerialName("base_commit")
    val baseCommit: String,
    val patch: String,
    @SerialName("test_patch")
    val testPatch: String? = null,
    @SerialName("problem_statement")
    val problemStatement: String,
    @SerialName("hints_text")
    val hintsText: String? = null,
    val tags: List<String>? = null,
    @SerialName("created_at")
    val createdAt: Instant,
    @SerialName("issue_numbers")
    val issueNumbers: List<String>? = null,
    @SerialName("FAIL_TO_PASS")
    val failToPass: List<TestSuite>? = null,
    @SerialName("PASS_TO_PASS")
    val passToPass: List<TestSuite>? = null,
    @SerialName("dockerfile_content")
    val dockerFileContent: String? = null,
    @SerialName("image_url")
    val imageUrl: String? = null,
    @SerialName("post_clone_script")
    val postCloneScript: String? = null,
    @SerialName("post_clone_script_name")
    val postCloneScriptName: String? = null,
    val url: String? = null,
    @SerialName("http_url")
    val httpUrl: String? = null,
    @SerialName("ssh_url")
    val sshUrl: String? = null,
    @SerialName("is_commit")
    val isCommit: Boolean? = null,
    val version: String? = null,
    val attempt: Int = 0,
    /** The strategy the task was last accepted or rejected under; null until it is. */
    @SerialName("validation_strategy")
    val validationStrategy: ValidationStrategy? = null,
    /**
     * What execution validation found besides the tests, kept so that a later run can validate the Dockerfile
     * without running the agent again. Opaque here: only the validation workers read it.
     */
    @SerialName("execution_validation_report")
    val executionValidationReport: JsonElement? = null,
)
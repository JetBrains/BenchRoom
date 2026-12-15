package org.jetbrains.research.benchmark.assistant.tasks.builder

import kotlin.time.Instant
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier

/**
 * Validation picks the URL the task is cloned from, so a task completed from an earlier acceptance, without
 * validating it, still needs this to get the one its run would have used.
 */
fun SWETaskBuilder.selectCloneUrl(cloneMethod: CloneMethod) {
    repository.url = when (cloneMethod) {
        CloneMethod.HTTP -> checkNotNull(repository.httpUrl) { "HTTP URL is not set for task $instanceId" }
        CloneMethod.SSH -> checkNotNull(repository.sshUrl) { "SSH URL is not set for task $instanceId" }
    }
}

interface TaskBuilderFactory {
    operator fun invoke(prId: PRIdentifier): SWETaskBuilder
    operator fun invoke(commit: Commit): SWETaskBuilder
}

/**
 * [strategy] is the validation strategy [tests] and the environment were accepted under, set once
 * execution validation accepted the task or reused an earlier acceptance.
 */
@Serializable
open class SWETaskBuilder(
    open val owner: String,
    open val repoName: String,
    open val changeId: String,
    open val instanceId: String = taskInstanceId(owner, repoName, changeId),
    open val repository: RepositoryBuilder = RepositoryBuilder(owner, repoName),
    open val codeChange: CodeChangeBuilder = CodeChangeBuilder(changeId),
    open var problemContext: SWETask.ProblemContext? = null,
    open var tests: SWETask.Tests? = null,
    open var strategy: ValidationStrategy? = null,
) {

    open fun build() = SWETask(
        instanceId     = instanceId,
        problemContext = checkNotNull(problemContext) { "problem context is required" },
        repository     = repository.build(),
        codeChange     = codeChange.build(),
        tests          = checkNotNull(tests) { "tests are required" },
    )

    override fun equals(other: Any?): Boolean {
        if (other !is SWETaskBuilder) return false
        return this.instanceId == other.instanceId
    }

    companion object {
        val factory: TaskBuilderFactory = object : TaskBuilderFactory {
            override fun invoke(prId: PRIdentifier) = SWETaskBuilder(
                owner = prId.repoOwner,
                repoName = prId.repoName,
                changeId = prId.changeId
            )

            override fun invoke(commit: Commit) = SWETaskBuilder(
                owner = commit.repoOwner,
                repoName = commit.repoName,
                changeId = commit.changeId
            )
        }
    }

    override fun hashCode(): Int {
        return instanceId.hashCode()
    }
}

@Serializable
data class RepositoryBuilder(
    val owner: String,
    val name: String,
    val fullName: String = "$owner/$name",
    var commit: String? = null,
    var version: String? = null,
    var url: String? = null,
    var httpUrl: String? = null,
    var sshUrl: String? = null,
    var environment: Environment? = null,
) {

    fun build() = SWETask.Repository(
        owner = owner,
        name = name,
        fullName = fullName,
        commit = checkNotNull(commit) {"base commit is required"},
        version = version,
        environment = environment,
        url = checkNotNull(url) {"url is required"},
    )
}

@Serializable
data class CodeChangeBuilder(
    val changeId: String,
    var codePatch: String? = null,
    var testPatch: String? = null,
    var createdAt: Instant? = null,
    var resolvingIssueIds: List<String>? = null,
    var isCommit: Boolean? = null
) {
    fun build() = SWETask.CodeChange(
        changeId = changeId,
        codePatch = checkNotNull(codePatch) {"code patch is required"},
        testPatch = checkNotNull(testPatch) {"test patch is required"},
        createdAt = checkNotNull(createdAt) {"created at is required"},
        resolvingIssueIds = checkNotNull(resolvingIssueIds) {"resolving issue ids are required"},
        isCommit = checkNotNull(isCommit) {"isCommit is required"},
    )

    internal fun modifiedFiles(): Set<String> = buildSet {
        codePatch?.let { patch ->
            PatchParser.parseFilePatches(patch).forEach { add(it.oldPath); add(it.newPath) }
        }
        testPatch?.let { patch ->
            PatchParser.parseFilePatches(patch).forEach { add(it.oldPath); add(it.newPath) }
        }
    }
}
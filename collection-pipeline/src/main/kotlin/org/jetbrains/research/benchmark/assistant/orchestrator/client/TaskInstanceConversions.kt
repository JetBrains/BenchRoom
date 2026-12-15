package org.jetbrains.research.benchmark.assistant.orchestrator.client

import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.PostCloneScript
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.CodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.RepositoryBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

fun TaskInstance.toSearchItem(): SearchItem<SWETaskBuilder> {
    val (owner, repoName) = repo.split("/", limit = 2)
    return SearchItem(
        value = SWETaskBuilder(
            owner = owner,
            repoName = repoName,
            changeId = changeId,
            instanceId = instanceId,
            repository = RepositoryBuilder(
                owner = owner,
                name = repoName,
                commit = baseCommit,
                version = version,
                url = url,
                sshUrl = sshUrl,
                httpUrl = httpUrl,
                environment = buildEnvironment(),
            ),
            codeChange = CodeChangeBuilder(
                changeId = changeId,
                codePatch = patch,
                testPatch = testPatch,
                createdAt = createdAt,
                resolvingIssueIds = issueNumbers.orEmpty(),
                isCommit = isCommit,
            ),
            problemContext = SWETask.ProblemContext(
                problemStatement = problemStatement,
                hintsText = hintsText,
                tags = tags?.toSet(),
            ),
            tests = buildTests(),
            strategy = validationStrategy,
        ),
        status = status,
        attempt = attempt,
    )
}

fun TaskInstance.toSWETask(): SWETask = toSearchItem().value.build()

fun SearchItem<SWETaskBuilder>.toTaskInstance(): TaskInstance = TaskInstance(
    instanceId = value.instanceId,
    changeId = value.changeId,
    repo = value.repository.fullName,
    baseCommit = checkNotNull(value.repository.commit) { "base commit is required" },
    patch = checkNotNull(value.codeChange.codePatch) { "code patch is required" },
    testPatch = value.codeChange.testPatch,
    problemStatement = checkNotNull(value.problemContext) { "problem context is required" }.problemStatement,
    hintsText = value.problemContext?.hintsText,
    tags = value.problemContext?.tags?.toList(),
    createdAt = checkNotNull(value.codeChange.createdAt) { "created at is required" },
    issueNumbers = value.codeChange.resolvingIssueIds,
    failToPass = value.tests?.failToPass,
    passToPass = value.tests?.passToPass,
    dockerFileContent = value.repository.environment?.dockerFileContent,
    imageUrl = value.repository.environment?.imageUrl,
    postCloneScript = value.repository.environment?.postCloneScript?.content,
    postCloneScriptName = value.repository.environment?.postCloneScript?.name,
    url = value.repository.url,
    httpUrl = value.repository.httpUrl,
    sshUrl = value.repository.sshUrl,
    isCommit = value.codeChange.isCommit,
    version = value.repository.version,
    status = status,
    attempt = attempt,
    validationStrategy = value.strategy,
)

fun SWETask.toTaskInstance(): TaskInstance = TaskInstance(
    instanceId = instanceId,
    changeId = codeChange.changeId,
    repo = repository.fullName,
    baseCommit = repository.commit,
    patch = codeChange.codePatch,
    testPatch = codeChange.testPatch,
    problemStatement = problemContext.problemStatement,
    hintsText = problemContext.hintsText,
    tags = problemContext.tags?.toList(),
    createdAt = codeChange.createdAt,
    issueNumbers = codeChange.resolvingIssueIds,
    failToPass = tests.failToPass,
    passToPass = tests.passToPass,
    dockerFileContent = repository.environment?.dockerFileContent,
    imageUrl = repository.environment?.imageUrl,
    postCloneScript = repository.environment?.postCloneScript?.content,
    postCloneScriptName = repository.environment?.postCloneScript?.name,
    url = repository.url,
    isCommit = codeChange.isCommit,
    version = repository.version,
    status = TaskStatus.PENDING,
)

private fun TaskInstance.buildEnvironment(): Environment? {
    val dockerfile = dockerFileContent ?: return null
    val scriptName = postCloneScriptName
    val scriptContent = postCloneScript
    val postClone = if (scriptName != null && scriptContent != null)
        PostCloneScript(name = scriptName, content = scriptContent)
    else null
    return Environment(dockerFileContent = dockerfile, imageUrl = imageUrl, postCloneScript = postClone)
}

private fun TaskInstance.buildTests(): SWETask.Tests? {
    val ftp = failToPass ?: return null
    val ptp = passToPass ?: emptyList()
    return SWETask.Tests(
        failToPass = ftp,
        passToPass = ptp,
    )
}

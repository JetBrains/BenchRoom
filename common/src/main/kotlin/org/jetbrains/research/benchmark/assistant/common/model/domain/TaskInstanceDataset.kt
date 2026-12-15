package org.jetbrains.research.benchmark.assistant.common.model.domain

/**
 * The dataset representation of a stored row.
 *
 * Not the pipeline's builder-based `toSWETask`: `RepositoryBuilder.build` requires a non-null `url`,
 * which a stored row may lack, and one such row must not fail everyone else's export.
 */
fun TaskInstance.toDatasetTask(): SWETask = SWETask(
    instanceId = instanceId,
    problemContext = SWETask.ProblemContext(
        problemStatement = problemStatement,
        hintsText = hintsText,
        tags = tags?.toSet(),
    ),
    repository = SWETask.Repository(
        // Only fullName reaches the file; these two are required by the type.
        owner = repo.substringBefore('/'),
        name = repo.substringAfter('/', ""),
        fullName = repo,
        commit = baseCommit,
        version = version,
        environment = datasetEnvironment(),
        url = url,
    ),
    codeChange = SWETask.CodeChange(
        changeId = changeId,
        codePatch = patch,
        // The format has no null test patch; the pipeline's builder defaults it the same way.
        testPatch = testPatch ?: "",
        createdAt = createdAt,
        resolvingIssueIds = issueNumbers,
        isCommit = isCommit,
    ),
    tests = SWETask.Tests(
        failToPass = failToPass ?: emptyList(),
        passToPass = passToPass ?: emptyList(),
    ),
)

/** `Environment` is the Dockerfile plus its trimmings, so without one there is nothing to write. */
private fun TaskInstance.datasetEnvironment(): Environment? {
    val dockerfile = dockerFileContent ?: return null
    val scriptName = postCloneScriptName
    val scriptContent = postCloneScript
    return Environment(
        dockerFileContent = dockerfile,
        imageUrl = imageUrl,
        postCloneScript = if (scriptName != null && scriptContent != null) {
            PostCloneScript(name = scriptName, content = scriptContent)
        } else null,
    )
}

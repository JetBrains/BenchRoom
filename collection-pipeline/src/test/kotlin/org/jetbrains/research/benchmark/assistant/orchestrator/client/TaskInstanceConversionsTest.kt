package org.jetbrains.research.benchmark.assistant.orchestrator.client

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TaskInstanceConversionsTest {

    companion object {
        private const val OWNER = "acme"
        private const val REPO_NAME = "my-repo"
        private const val REPO_FULL = "$OWNER/$REPO_NAME"
        private const val CHANGE_ID = "42"
        private const val INSTANCE_ID = "${OWNER}_${REPO_NAME}-${CHANGE_ID}"
        private const val BASE_COMMIT = "abc1234"
        private const val PATCH = "diff --git a/Foo.kt"
        private const val TEST_PATCH = "diff --git a/FooTest.kt"
        private const val PROBLEM_STATEMENT = "Fix the bug"
        private const val HINTS_TEXT = "Look at line 10"
        private const val DOCKERFILE = "FROM openjdk:21"
        private const val IMAGE_URL = "registry.example/acme/my-repo:42"
        private const val POST_CLONE_SCRIPT = "mvn install"
        private const val POST_CLONE_SCRIPT_NAME = "setup.sh"
        private const val URL = "https://github.com/$REPO_FULL"
        private const val VERSION = "1.0"
        private val CREATED_AT = Instant.parse("2024-06-01T12:00:00Z")
        private val ISSUE_NUMBERS = listOf("10", "11")
        private val TAGS = listOf("bug", "jvm")
        private val FAIL_TO_PASS = listOf(TestSuite("FooTest#testBar", "mvn test -Dtest=FooTest#testBar"))
        private val PASS_TO_PASS = listOf(TestSuite("FooTest#testBaz"))
    }

    private fun fullTaskInstance() = TaskInstance(
        instanceId = INSTANCE_ID,
        status = TaskStatus.PENDING,
        changeId = CHANGE_ID,
        repo = REPO_FULL,
        baseCommit = BASE_COMMIT,
        patch = PATCH,
        testPatch = TEST_PATCH,
        problemStatement = PROBLEM_STATEMENT,
        hintsText = HINTS_TEXT,
        tags = TAGS,
        createdAt = CREATED_AT,
        issueNumbers = ISSUE_NUMBERS,
        failToPass = FAIL_TO_PASS,
        passToPass = PASS_TO_PASS,
        dockerFileContent = DOCKERFILE,
        imageUrl = IMAGE_URL,
        postCloneScript = POST_CLONE_SCRIPT,
        postCloneScriptName = POST_CLONE_SCRIPT_NAME,
        url = URL,
        isCommit = false,
        version = VERSION,
        attempt = 2,
    )

    // ── TaskInstance → SWETaskBuilder ────────────────────────────────────

    @Test
    fun `toSWETaskBuilder maps identity fields`() {
        val builder = fullTaskInstance().toSearchItem().value

        assertEquals(INSTANCE_ID, builder.instanceId)
        assertEquals(CHANGE_ID, builder.changeId)
        assertEquals(OWNER, builder.owner)
        assertEquals(REPO_NAME, builder.repoName)
    }

    @Test
    fun `toSWETaskBuilder maps repository fields`() {
        val repo = fullTaskInstance().toSearchItem().value.repository

        assertEquals(OWNER, repo.owner)
        assertEquals(REPO_NAME, repo.name)
        assertEquals(REPO_FULL, repo.fullName)
        assertEquals(BASE_COMMIT, repo.commit)
        assertEquals(VERSION, repo.version)
        assertEquals(URL, repo.url)
    }

    @Test
    fun `toSWETaskBuilder maps setup scripts`() {
        val scripts = fullTaskInstance().toSearchItem().value.repository.environment!!

        assertEquals(DOCKERFILE, scripts.dockerFileContent)
        assertEquals(IMAGE_URL, scripts.imageUrl)
        assertEquals(POST_CLONE_SCRIPT_NAME, scripts.postCloneScript!!.name)
        assertEquals(POST_CLONE_SCRIPT, scripts.postCloneScript!!.content)
    }

    @Test
    fun `toSWETaskBuilder maps code change fields`() {
        val codeChange = fullTaskInstance().toSearchItem().value.codeChange

        assertEquals(CHANGE_ID, codeChange.changeId)
        assertEquals(PATCH, codeChange.codePatch)
        assertEquals(TEST_PATCH, codeChange.testPatch)
        assertEquals(CREATED_AT, codeChange.createdAt)
        assertEquals(ISSUE_NUMBERS, codeChange.resolvingIssueIds)
        assertEquals(false, codeChange.isCommit)
    }

    @Test
    fun `toSWETaskBuilder maps problem context`() {
        val ctx = fullTaskInstance().toSearchItem().value.problemContext!!

        assertEquals(PROBLEM_STATEMENT, ctx.problemStatement)
        assertEquals(HINTS_TEXT, ctx.hintsText)
        assertEquals(TAGS.toSet(), ctx.tags)
    }

    @Test
    fun `toSWETaskBuilder maps tests`() {
        val tests = fullTaskInstance().toSearchItem().value.tests!!

        assertEquals(1, tests.failToPass.size)
        assertEquals(FAIL_TO_PASS[0].name, tests.failToPass[0].name)
        assertEquals(FAIL_TO_PASS[0].executionCommand, tests.failToPass[0].executionCommand)
        assertEquals(1, tests.passToPass.size)
        assertEquals(PASS_TO_PASS[0].name, tests.passToPass[0].name)
    }

    @Test
    fun `toSWETaskBuilder sets null setupScripts when no dockerfile`() {
        val item = fullTaskInstance().copy(dockerFileContent = null)
        assertNull(item.toSearchItem().value.repository.environment)
    }

    @Test
    fun `toSWETaskBuilder sets null tests when failToPass is absent`() {
        val item = fullTaskInstance().copy(failToPass = null)
        assertNull(item.toSearchItem().value.tests)
    }

    @Test
    fun `toSWETaskBuilder preserves null version`() {
        val item = fullTaskInstance().copy(version = null)
        assertNull(item.toSearchItem().value.repository.version)
    }

    // ── TaskInstance → SWETask ────────────────────────────────────────────

    @Test
    fun `toSWETask builds a fully populated SWETask`() {
        val task = fullTaskInstance().toSWETask()

        assertEquals(INSTANCE_ID, task.instanceId)
        assertEquals(PROBLEM_STATEMENT, task.problemContext.problemStatement)
        assertEquals(BASE_COMMIT, task.repository.commit)
        assertEquals(PATCH, task.codeChange.codePatch)
        assertEquals(1, task.tests.failToPass.size)
    }

    @Test
    fun `toSWETask treats absent issue numbers as an empty list`() {
        val task = fullTaskInstance().copy(issueNumbers = null).toSWETask()

        assertEquals(emptyList<String>(), task.codeChange.resolvingIssueIds)
    }

    // ── SWETaskBuilder → TaskInstance ────────────────────────────────────

    @Test
    fun `SWETaskBuilder toTaskInstance round-trips all fields`() {
        val original = fullTaskInstance()
        val builder = original.toSearchItem()
        val result = builder.toTaskInstance()

        assertEquals(original.instanceId, result.instanceId)
        assertEquals(original.changeId, result.changeId)
        assertEquals(original.repo, result.repo)
        assertEquals(original.baseCommit, result.baseCommit)
        assertEquals(original.patch, result.patch)
        assertEquals(original.testPatch, result.testPatch)
        assertEquals(original.problemStatement, result.problemStatement)
        assertEquals(original.hintsText, result.hintsText)
        assertEquals(original.tags, result.tags)
        assertEquals(original.createdAt, result.createdAt)
        assertEquals(original.issueNumbers, result.issueNumbers)
        assertEquals(original.dockerFileContent, result.dockerFileContent)
        assertEquals(original.imageUrl, result.imageUrl)
        assertEquals(original.postCloneScript, result.postCloneScript)
        assertEquals(original.postCloneScriptName, result.postCloneScriptName)
        assertEquals(original.url, result.url)
        assertEquals(original.isCommit, result.isCommit)
        assertEquals(original.version, result.version)
        assertEquals(original.attempt, result.attempt)
    }

    @Test
    fun `SWETaskBuilder toTaskInstance maps test suites`() {
        val result = fullTaskInstance().toSearchItem().toTaskInstance()

        assertEquals(1, result.failToPass!!.size)
        assertEquals(FAIL_TO_PASS[0].name, result.failToPass!![0].name)
        assertEquals(FAIL_TO_PASS[0].executionCommand, result.failToPass!![0].executionCommand)
        assertEquals(1, result.passToPass!!.size)
    }

    // ── SWETask → TaskInstance ────────────────────────────────────────────

    @Test
    fun `SWETask toTaskInstance maps all fields`() {
        val task = fullTaskInstance().toSWETask()
        val result = task.toTaskInstance()

        assertEquals(INSTANCE_ID, result.instanceId)
        assertEquals(CHANGE_ID, result.changeId)
        assertEquals(REPO_FULL, result.repo)
        assertEquals(BASE_COMMIT, result.baseCommit)
        assertEquals(PATCH, result.patch)
        assertEquals(TEST_PATCH, result.testPatch)
        assertEquals(PROBLEM_STATEMENT, result.problemStatement)
        assertEquals(HINTS_TEXT, result.hintsText)
        assertEquals(CREATED_AT, result.createdAt)
        assertEquals(ISSUE_NUMBERS, result.issueNumbers)
        assertEquals(DOCKERFILE, result.dockerFileContent)
        assertEquals(IMAGE_URL, result.imageUrl)
        assertEquals(POST_CLONE_SCRIPT, result.postCloneScript)
        assertEquals(POST_CLONE_SCRIPT_NAME, result.postCloneScriptName)
        assertEquals(URL, result.url)
        assertEquals(false, result.isCommit)
        assertEquals(VERSION, result.version)
    }

    @Test
    fun `SWETask toTaskInstance maps test suites`() {
        val task = fullTaskInstance().toSWETask()
        val result = task.toTaskInstance()

        assertEquals(1, result.failToPass!!.size)
        assertEquals(FAIL_TO_PASS[0].name, result.failToPass!![0].name)
        assertEquals(FAIL_TO_PASS[0].executionCommand, result.failToPass!![0].executionCommand)
        assertEquals(1, result.passToPass!!.size)
    }

    @Test
    fun `SWETask toTaskInstance does not fabricate exec-validation status`() {
        val task = fullTaskInstance().toSWETask()
        val result = task.toTaskInstance()

        assertEquals(TaskStatus.PENDING, result.status)
    }
}

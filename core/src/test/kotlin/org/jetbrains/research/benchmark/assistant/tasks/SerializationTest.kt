package org.jetbrains.research.benchmark.assistant.tasks

import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import java.nio.file.Paths
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToJson
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToString

class SerializationTest {

    val sweJson = readResource("/test-dataset-swe.json")
    val sweJsonWithOptionalFields = readResource("/test-dataset-swe-with-optional-fields.json")
    val dpaiaJson = readResource("/test-dataset-dpaia.json")

    fun readResource(resource: String): JsonElement {
        val datasetPath = Paths.get(javaClass.getResource(resource)!!.toURI())
        val json = Json.parseToJsonElement(datasetPath.readText())
        return json
    }

    @Test
    fun `parsing and writing basic swe tasks does not change format`() {
        val tasks = extractTasksFromJson(sweJson, SWETask.serializer())
        val resultJson = serializeTasksToJson(tasks, SWETask.serializer())
        resultJson.assertContainsEntriesIn(sweJson)
    }

    @Test
    fun `can parse and write optional fields for swe tasks`() {
        val tasks = extractTasksFromJson(sweJsonWithOptionalFields, SWETask.serializer())
        val resultJson = serializeTasksToJson(tasks, SWETask.serializer())
        resultJson.assertContainsEntriesIn(sweJsonWithOptionalFields)
    }

    @Test
    fun `can deal with unknown fields and write them back`() {
        val tasks = extractTasksFromJson(dpaiaJson, SWETask.serializer())
        val resultJson = serializeTasksToJson(tasks, SWETask.serializer())
        resultJson.assertContainsEntriesIn(dpaiaJson)
    }

    @Test
    fun `can serialize and deserialize SWETask instance ID`() {
        val task = TestDataFactory.dummySWETask(
            owner = "testOwner",
            repo = "testRepo",
            changeId = "42"
        )

        val serialized = serializeTasksToString(listOf(task), SWETask.serializer())
        val parsed = Json.parseToJsonElement(serialized)
        val deserialized = extractTasksFromJson(parsed, SWETask.serializer())

        assertEquals(task.instanceId, deserialized[0].instanceId)
    }

    @Test
    fun `can serialize and deserialize SWETask problem context`() {
        val task = TestDataFactory.dummySWETask(
            problemContext = SWETask.ProblemContext(
                problemStatement = "Fix the bug",
                hintsText = "Look at the tests",
                tags = setOf("bug")
            )
        )

        val serialized = serializeTasksToString(listOf(task), SWETask.serializer())
        val parsed = Json.parseToJsonElement(serialized)
        val deserialized = extractTasksFromJson(parsed, SWETask.serializer())

        assertEquals(task.problemContext, deserialized[0].problemContext)
    }

    @Test
    fun `can serialize and deserialize SWETask repository`() {
        val task = TestDataFactory.dummySWETask(
            owner = "testOwner",
            repo = "testRepo",
            repository = SWETask.Repository(
                owner = "testOwner",
                name = "testRepo",
                commit = "abc123def",
                version = "1.2.3"
            )
        )

        val serialized = serializeTasksToString(listOf(task), SWETask.serializer())
        val parsed = Json.parseToJsonElement(serialized)
        val deserialized = extractTasksFromJson(parsed, SWETask.serializer())

        assertEquals(task.repository, deserialized[0].repository)
    }

    @Test
    fun `can serialize and deserialize SWETask repository with null version`() {
        val task = TestDataFactory.dummySWETask(
            owner = "testOwner",
            repo = "testRepo",
            repository = SWETask.Repository(
                owner = "testOwner",
                name = "testRepo",
                commit = "abc123def",
                version = null,
            )
        )

        val serialized = serializeTasksToString(listOf(task), SWETask.serializer())
        val parsed = Json.parseToJsonElement(serialized)
        val deserialized = extractTasksFromJson(parsed, SWETask.serializer())

        assertEquals(task.repository, deserialized[0].repository)
    }

    @Test
    fun `can serialize and deserialize SWETask code change`() {
        val task = TestDataFactory.dummySWETask(
            codeChange = SWETask.CodeChange(
                changeId = "42",
                resolvingIssueIds = listOf("123", "456"),
                codePatch = "code patch content",
                testPatch = "test patch content",
                createdAt = Instant.parse("2024-01-15T10:30:00Z"),
                isCommit = false
            )
        )

        val serialized = serializeTasksToString(listOf(task), SWETask.serializer())
        val parsed = Json.parseToJsonElement(serialized)
        val deserialized = extractTasksFromJson(parsed, SWETask.serializer())

        assertEquals(task.codeChange.codePatch, deserialized[0].codeChange.codePatch)
    }

    @Test
    fun `can serialize and deserialize SWETask tests`() {
        val task = TestDataFactory.dummySWETask(
            tests = SWETask.Tests(
                failToPass = listOf(
                    TestSuite("test1", "mvn test -Dtest=Test1"),
                    TestSuite("test2", "mvn test -Dtest=Test2")
                ),
                passToPass = listOf(
                    TestSuite("test3", "mvn test -Dtest=Test3")
                )
            )
        )

        val serialized = serializeTasksToString(listOf(task), SWETask.serializer())
        val parsed = Json.parseToJsonElement(serialized)
        val deserialized = extractTasksFromJson(parsed, SWETask.serializer())

        assertEquals(task.tests, deserialized[0].tests)
    }

    private fun JsonElement.assertContainsEntriesIn(array: JsonElement) {
        this as JsonArray
        array as JsonArray
        val firstTaskFromFirstTaskList = this[0] as JsonObject
        val firstTaskFromSecondTaskList = array[0] as JsonObject
        firstTaskFromFirstTaskList.assertContainsEntriesIn(firstTaskFromSecondTaskList)
    }

    private fun JsonObject.assertContainsEntriesIn(task: JsonObject) {
        for (entry in task) {
            assert(this.containsKey(entry.key)) { "Missing entry ${entry.key} in the first object" }
        }
    }
}
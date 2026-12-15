package org.jetbrains.research.benchmark.assistant.common.model.domain.serialization

import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask

object SWETaskJSONSerializer : KSerializer<SWETask> {
    const val UNKNOWN_VERSION = "unknown"

    override val descriptor: SerialDescriptor
        get() = FlatSWETask.serializer().descriptor

    override fun serialize(
        encoder: Encoder,
        value: SWETask
    ) {
        val jsonEncoder = encoder.asJsonEncoder()
        val element = jsonEncoder.json.encodeToJsonElement(FlatSWETask.serializer(), value.flatten()) as JsonObject
        val extendedElement = element.extend(value.unknownEntries)

        jsonEncoder.encodeJsonElement(extendedElement)
    }

    override fun deserialize(decoder: Decoder): SWETask {
        val jsonDecoder = decoder.asJsonDecoder()
        val element = jsonDecoder.decodeJsonElement() as JsonObject

        val unknownEntries = getUnknownEntries(element)

        val flatTask = parseFlatTask(element)
        return flatTask.toSWETask(unknownEntries)
    }

    private fun parseFlatTask(element: JsonObject): FlatSWETask {
        val tolerantJson = Json { ignoreUnknownKeys = true }
        return tolerantJson.decodeFromJsonElement(FlatSWETask.serializer(), element)
    }

    private fun getUnknownEntries(element: JsonObject): Map<String, JsonElement> {
        return element.filterKeys { it !in getKnownKeys() }
    }

    private fun getKnownKeys() = FlatSWETask.serializer()
        .descriptor
        .elementNames
        .toSet()

    @Serializable
    data class FlatSWETask(
        @SerialName("instance_id")
        val instanceId: String,
        val repo: String,
        @SerialName("issue_numbers")
        @Serializable(with = StringifiedStringListSerializer::class)
        val issueNumbers: List<String>? = null,
        @SerialName("base_commit")
        val baseCommit: String,
        val patch: String,
        @SerialName("test_patch")
        val testPatch: String,
        @SerialName("problem_statement")
        val problemStatement: String,
        @SerialName("hints_text")
        val hintsText: String? = null,
        @Serializable(with = StringifiedStringListSerializer::class)
        val tags: List<String>? = null,
        @SerialName("created_at")
        @Serializable(with = AlmostISO8601Serializer::class)
        val createdAt: Instant,
        @SerialName("FAIL_TO_PASS")
        @Serializable(with = StringifiedStringListSerializer::class)
        val failToPass: List<String>,
        @SerialName("PASS_TO_PASS")
        @Serializable(with = StringifiedStringListSerializer::class)
        val passToPass: List<String>,
        val version: String? = null,
        @SerialName("fail_to_pass_test_execution_commands")
        val failToPassTestExecutionCommands: List<String>? = null,
        @SerialName("pass_to_pass_test_execution_commands")
        val passToPassTestExecutionCommands: List<String>? = null,
        @SerialName("environment")
        val environment: Environment? = null,
        val url: String? = null,
        @SerialName("is_commit")
        val isCommit: Boolean? = null
    ) {
        fun toSWETask(unknownEntries: Map<String, JsonElement>) = SWETask(
            instanceId = this.instanceId,
            problemContext = SWETask.ProblemContext(
                problemStatement = this.problemStatement,
                hintsText = this.hintsText,
                tags = this.tags?.toSet()
            ),
            repository = SWETask.Repository(
                owner = this.repo.split("/")[0],
                name = this.repo.split("/")[1],
                fullName = this.repo,
                commit = this.baseCommit,
                version = this.version?.takeUnless { it == UNKNOWN_VERSION },
                environment = this.environment,
                url = this.url
            ),
            codeChange = SWETask.CodeChange(
                changeId = instanceId.split("-").last(),
                codePatch = this.patch,
                testPatch = this.testPatch,
                createdAt = this.createdAt,
                resolvingIssueIds = this.issueNumbers,
                isCommit = this.isCommit
            ),
            tests = SWETask.Tests(
                failToPass = this.failToPass.toTestSuiteList(this.failToPassTestExecutionCommands),
                passToPass = this.passToPass.toTestSuiteList(this.passToPassTestExecutionCommands)
            ),
            unknownEntries = unknownEntries
        )

        fun List<String>.toTestSuiteList(commands: List<String>?): List<TestSuite> {
            if (commands == null) return this.map { TestSuite(it) }

            return this.zip(commands).map {
                (name, command) -> TestSuite(name, command)
            }
        }

        fun toJsonObject(jsonEncoder: JsonEncoder) : JsonObject {
            val json = jsonEncoder.json
            return json.encodeToJsonElement(
                serializer(),
                this
            ) as JsonObject
        }
    }

    fun SWETask.flatten() = FlatSWETask(
        instanceId = this.instanceId,
        repo = this.repository.fullName,
        issueNumbers = this.codeChange.resolvingIssueIds,
        baseCommit = this.repository.commit,
        patch = this.codeChange.codePatch,
        testPatch = this.codeChange.testPatch,
        problemStatement = this.problemContext.problemStatement,
        hintsText = this.problemContext.hintsText,
        tags = this.problemContext.tags?.toList(),
        createdAt = this.codeChange.createdAt,
        failToPass = this.tests.failToPass.map { it.name },
        passToPass = this.tests.passToPass.map { it.name },
        failToPassTestExecutionCommands = this.tests.failToPass.mapNotNull { it.executionCommand }.ifEmpty { null },
        passToPassTestExecutionCommands = this.tests.passToPass.mapNotNull { it.executionCommand }.ifEmpty { null },
        version = this.repository.version ?: UNKNOWN_VERSION,
        environment = this.repository.environment,
        url = this.repository.url
    )

    fun JsonObject.toSWETask(jsonDecoder: JsonDecoder): SWETask {
        return jsonDecoder.json.decodeFromJsonElement(
            SWETask.serializer(),
            this
        )
    }

    fun JsonObject.extend(extra: Map<String, JsonElement>): JsonObject =
        buildJsonObject {
            // existing entries
            this@extend.forEach { (k, v) -> put(k, v) }
            // new/overriding entries
            extra.forEach { (k, v) -> put(k, v) }
        }
}

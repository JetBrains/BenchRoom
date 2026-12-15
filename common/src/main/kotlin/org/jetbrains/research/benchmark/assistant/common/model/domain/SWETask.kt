package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import org.jetbrains.research.benchmark.assistant.common.model.domain.serialization.SWETaskJSONSerializer
import org.jetbrains.research.benchmark.assistant.common.util.prettyJson

@Serializable(with = SWETaskJSONSerializer::class)
open class SWETask(
    open val instanceId: String,
    open val problemContext: ProblemContext,
    open val repository: Repository,
    open val codeChange: CodeChange,
    open val tests: Tests,
    open val unknownEntries: Map<String, JsonElement> = emptyMap(),
) : Comparable<SWETask> {

    @Serializable
    data class ProblemContext(
        val problemStatement: String,
        val hintsText: String?,
        val tags: Set<String>? = null
    )

    data class Repository(
        val owner: String,
        val name: String,
        val fullName: String = "$owner/$name",
        val commit: String,
        val version: String?,
        val environment: Environment? = null,
        val url: String? = null,
    )

    data class CodeChange(
        val changeId: String,
        val codePatch: String,
        val testPatch: String,
        val createdAt: Instant,
        val resolvingIssueIds: List<String>?,
        val isCommit: Boolean? = null
    )

    @Serializable
    data class Tests(
        val failToPass: List<TestSuite>,
        val passToPass: List<TestSuite>,
    )


    override fun compareTo(other: SWETask): Int {
        return instanceId.compareTo(other.instanceId)
    }

    override fun toString(): String {
        return prettyJson.encodeToString(serializer(), this)
    }
}
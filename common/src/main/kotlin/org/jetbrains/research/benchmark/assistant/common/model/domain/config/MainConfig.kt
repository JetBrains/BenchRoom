package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.times

/** Reusable main settings shared by presets and runtime configs; per-run values live in [RunParameters]. */
@Serializable
data class MainConfig(
    @SerialName("dataset_type")
    val datasetType: DatasetType = DatasetType.HARBOR,
    @SerialName("vcs")
    val vcs: VcsId,
    @SerialName("issue_system")
    val issueSystem: IssueSystem,
    @SerialName("code_change_type")
    val codeChangeType: CodeChangeType,
    @SerialName("code_change_cutoff_months")
    val codeChangeCutoffMonths: Int,
    @SerialName("artifacts")
    val artifacts: ArtifactsConfig? = null,
) {
    @Transient
    val cutOffDate = Clock.System.now().minus(codeChangeCutoffMonths * 30.days)

    init {
        artifacts?.validate()
    }

    companion object
}

/** Jira instance read when no [IssueSystem.url] is configured. The one default there is. */
const val DEFAULT_JIRA_URL = "https://issues.apache.org/jira/"

enum class DatasetType { JSON, HARBOR }

@Serializable
data class ArtifactsConfig(
    @SerialName("tag")
    val tag: String,
    @SerialName("root")
    private val rootString: String = "artifacts",
) {
    val root: Path
        get() = Path.of(rootString)

    fun validate() {
        require(tag.isNotBlank()) {
            "artifacts.tag must not be empty when artifacts configuration is provided"
        }
    }
}

@Serializable
enum class VcsId { GITHUB }

@Serializable
enum class IssueSystemId { GITHUB, YOUTRACK, JIRA }

/**
 * Which issue tracker to read, and where that provider's instance lives when configured. Keeping the two together
 * means a provider cannot be changed without its instance coming along.
 */
@Serializable(with = IssueSystemSerializer::class)
data class IssueSystem(
    val provider: IssueSystemId,
    val url: String? = null,
) {
    /**
     * Only meaningful when [provider] is [IssueSystemId.JIRA]. A blank [url] falls back rather than
     * being passed on: the field is free text in the UI, and clearing it must not resolve relative
     * to whatever host the process happens to run on.
     */
    val jiraUrl: String get() = url?.takeIf { it.isNotBlank() } ?: DEFAULT_JIRA_URL
}

/**
 * Reads both `"issue_system": "jira"` and `"issue_system": { "provider": "jira", "url": ... }`, so
 * every config written before the nested form keeps loading. Always writes the nested form.
 */
internal object IssueSystemSerializer : KSerializer<IssueSystem> {

    @Serializable
    @SerialName("IssueSystem")
    private data class Surrogate(val provider: IssueSystemId, val url: String? = null)

    override val descriptor: SerialDescriptor = Surrogate.serializer().descriptor

    override fun deserialize(decoder: Decoder): IssueSystem {
        val input = decoder as JsonDecoder
        val element = input.decodeJsonElement()
        // Decoding through the owning Json keeps its settings, `decodeEnumsCaseInsensitive`
        // above all: every config on disk spells the provider in lower case.
        if (element is JsonPrimitive) {
            return IssueSystem(input.json.decodeFromJsonElement(IssueSystemId.serializer(), element))
        }
        val surrogate = input.json.decodeFromJsonElement(Surrogate.serializer(), element)
        return IssueSystem(surrogate.provider, surrogate.url)
    }

    override fun serialize(encoder: Encoder, value: IssueSystem) {
        val output = encoder as JsonEncoder
        output.encodeSerializableValue(Surrogate.serializer(), Surrogate(value.provider, value.url))
    }
}

@Serializable
enum class CodeChangeType { COMMIT, PR }

package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response

import kotlinx.serialization.Serializable

@Serializable
internal data class YouTrackIssueResponse(
    val id: String,
    val summary: String,
    val description: String? = null,
    val customFields: List<CustomField>
) {
    /**
     * Data class that holds custom fields for YouTrack issues. We need to use a custom serializer because the format in
     * in which the YouTrack API returns these fields is unpredictable, the value can be either an array or an object.
     */
    @Serializable(with = CustomFieldSerializer::class)
    data class CustomField(
        val name: String,
        val value: String? = null,
    )
}

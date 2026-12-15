package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.orchestrator.model.request.StartSearchRunRequest

/**
 * Users of the [StartSearchRunRequest] request class should provide a [CollectionTarget] to specify the collection to use.
 *
 * If they want to start a search in the existing collection then collection id must be passed, otherwise a new collection tag.
 * If collection is already created by the caller and [CreateNew] is used with the same tag, then the whole request fails with `409 Conflict` http error.
 */
@Serializable
sealed interface CollectionTarget {
    @Serializable
    @SerialName("use_existing")
    data class UseExisting(val collectionId: String) : CollectionTarget

    @Serializable
    @SerialName("create_new")
    data class CreateNew(val collectionTag: String) : CollectionTarget
}
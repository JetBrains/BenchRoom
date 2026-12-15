package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class StatusResponse(
    val status: String,
    // The API encodes defaults; without this every plain {"status": "ok"} would also carry "reason": null.
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val reason: String? = null,
)

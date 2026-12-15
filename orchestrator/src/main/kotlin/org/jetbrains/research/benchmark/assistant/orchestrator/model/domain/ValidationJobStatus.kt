package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

enum class ValidationJobStatus {
    PENDING,        // waiting to be scheduled
    QUEUED,         // sent to TeamCity, waiting to start
    RUNNING,        // TeamCity build is running
    SUCCESS,        // validation passed
    FAILED,         // validation failed
    CANCELLED,      // cancelled by user or parent run cancellation
    UNKNOWN;        // predates status tracking; only TeamCity knows how it ended
}

package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable

@Serializable
enum class TaskStatus { PENDING, RUNNING, SUCCESS, FAILED }
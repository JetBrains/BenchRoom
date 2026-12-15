package org.jetbrains.research.benchmark.assistant.orchestrator.client

import java.io.IOException

/** The orchestrator answered 410 Gone: the task a write names was removed from its collection after it was claimed. */
class TaskRemovedException(message: String) : IOException(message)

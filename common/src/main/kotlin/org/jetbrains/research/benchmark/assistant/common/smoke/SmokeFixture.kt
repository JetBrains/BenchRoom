package org.jetbrains.research.benchmark.assistant.common.smoke

import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

/**
 * The deterministic tasks the smoke-mode pipeline workers produce. Shared so the Orchestrator smoke
 * test expects exactly the values the workers write.
 */
object SmokeFixture {
    const val ACCEPTED = "accepted"
    const val REJECTED = "rejected"
    const val ACCEPTED_TASK_PREFIX = "smoke-$ACCEPTED-"
    const val REJECTED_TASK_PREFIX = "smoke-$REJECTED-"

    const val OWNER = "benchroom-smoke"
    const val REPO_NAME = "fixture"
    const val REPO = "$OWNER/$REPO_NAME"
    const val BASE_COMMIT = "0000000000000000000000000000000000000000"
    const val URL = "https://example.invalid/benchroom-smoke/fixture"
    const val PATCH = "diff --git a/source.txt b/source.txt\n"
    const val TEST_PATCH = "diff --git a/test.txt b/test.txt\n"
    const val DOCKERFILE = "FROM alpine:3.20\n"
    const val IMAGE_URL = "alpine:3.20"

    val environment = Environment(DOCKERFILE, imageUrl = IMAGE_URL)

    /** The fixture validates nothing; its task ids are unique to the run, so its outcomes never meet a real task's. */
    val VALIDATION_STRATEGY = ValidationStrategy.SWE_BENCH

    fun instanceId(outcome: String, runId: String) = "smoke-$outcome-$runId"

    fun changeId(outcome: String, runId: String) = "$outcome-$runId"

    fun problemStatement(outcome: String) = "Deterministic $outcome task for the remote Orchestrator smoke test"

    fun tags(outcome: String) = setOf("smoke", outcome)

    fun failToPass(outcome: String) = listOf(TestSuite("smoke.$outcome", executionCommand = "true"))

    fun passToPass(outcome: String) = listOf(TestSuite("smoke.$outcome.regression", executionCommand = "exit 0"))
}

package org.jetbrains.research.benchmark.assistant.docker.content.bake

/** Why [step] failed the bake, or `null` when it did not. */
internal suspend fun bakeFailureOf(step: suspend () -> Unit): String? = try {
    step()
    null
} catch (failed: BakeFailedException) {
    failed.message
}

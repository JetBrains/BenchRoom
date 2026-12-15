package org.jetbrains.research.benchmark.assistant.docker.content.bake

/**
 * A bake step that found the image cannot be saved. Deliberately not an `IllegalStateException`: a failed `check` is
 * not caught as a bake failure.
 */
internal class BakeFailedException(reason: String) : Exception(reason)

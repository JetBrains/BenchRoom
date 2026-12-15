package org.jetbrains.research.benchmark.assistant.util

/**
 * A service refused the credential itself, or will refuse it until its quota refills, so every later request would
 * fail the same way. It stops the run instead of being absorbed per item: read as "no issue", "not found" or a
 * failed task, a rejected token ends a run with nothing found and no error, and uses up every task's tries.
 */
class CredentialRejectedException(message: String) : RuntimeException(message)

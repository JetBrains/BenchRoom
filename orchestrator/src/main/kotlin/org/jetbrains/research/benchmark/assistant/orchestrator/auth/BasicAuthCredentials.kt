package org.jetbrains.research.benchmark.assistant.orchestrator.auth

import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken

/**
 * Credentials for a caller that authenticates via HTTP Basic.
 * [UserCredentials] resolves to a [CallerIdentity.User], while [ServiceCredentials] resolves to
 * a [CallerIdentity.Service].
 */
const val TEAMCITY_WEBHOOK_SERVICE = "teamcity-webhook"

sealed interface BasicAuthCredentials {
    val username: String
    val password: SecretToken

    data class UserCredentials(
        override val username: String,
        override val password: SecretToken,
        val email: String,
    ) : BasicAuthCredentials

    data class ServiceCredentials(
        val serviceName: String,
        override val username: String,
        override val password: SecretToken,
    ) : BasicAuthCredentials
}

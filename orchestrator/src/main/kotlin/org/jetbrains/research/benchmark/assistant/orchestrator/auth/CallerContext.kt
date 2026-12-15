package org.jetbrains.research.benchmark.assistant.orchestrator.auth


/**
 * An authenticated caller together with the [OwnerScope] the visibility policy grants them,
 * resolved once per request by [configureAuth].
 *
 * The two halves answer different questions and both are needed downstream: [caller] is who acts
 * (and owns whatever they create), [scope] is whose rows they may see and modify. [authDisabled]
 * is true only when AUTH_ENABLED=false (local development): every request is attributed to the dev
 * user then, so guards on who the caller is let it through.
 */
data class CallerContext(val caller: CallerIdentity, val scope: OwnerScope, val authDisabled: Boolean = false) {
    val user: CallerIdentity.User? get() = caller as? CallerIdentity.User
}

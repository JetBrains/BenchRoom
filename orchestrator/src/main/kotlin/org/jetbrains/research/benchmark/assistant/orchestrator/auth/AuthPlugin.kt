package org.jetbrains.research.benchmark.assistant.orchestrator.auth

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.util.AttributeKey
import org.jetbrains.research.benchmark.assistant.common.util.BASIC_AUTH_HEADER
import org.jetbrains.research.benchmark.assistant.common.util.decodeBasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.ErrorResponse
import org.slf4j.LoggerFactory
import java.security.MessageDigest

/** Header populated by a trusted authentication gateway after it verifies the caller. */
const val ACCESS_TOKEN_HEADER = "X-Auth-Request-Access-Token"

private val CallerContextKey = AttributeKey<CallerContext>("CallerContext")

private val logger = LoggerFactory.getLogger("org.jetbrains.research.benchmark.assistant.orchestrator.auth")

/**
 * Authenticated caller and the owner scope resolved for them. Set on every authenticated API
 * route; health probes and non-API paths are exempt.
 */
val ApplicationCall.callerContext: CallerContext
    get() = attributes[CallerContextKey]

/** Authenticated identity of the caller, for routes that need it without a scope. */
val ApplicationCall.callerIdentity: CallerIdentity
    get() = callerContext.caller

/** Owner scope of the caller, for routes that need it without the identity. */
val ApplicationCall.callerScope: OwnerScope
    get() = callerContext.scope

/**
 * The authenticated human caller.
 * Throws for service accounts — reach for it only on routes a `userOnly` guard protects;
 * use [callerContext].owner when the call site handles both kinds of caller.
 */
val ApplicationCall.callerUser: CallerIdentity.User
    get() = callerContext.user
        ?: error("Service account cannot own data; is the route missing an access guard?")

/**
 * Authenticates every `/api` request and attaches the caller's [CallerContext] to the call. Health
 * probes (`/api/health/...`) and non-API paths are exempt so deployments can check service health
 * independently of caller authentication. Protect health routes at the network layer if needed.
 *
 * Two authentication mechanisms, both verified here rather than trusted from headers:
 * - **Google Auth**: a trusted authentication gateway forwards the caller's access token in
 *   [ACCESS_TOKEN_HEADER]; [verifier] checks it against Google and yields the verified email,
 *   which [resolveUser] turns into the provisioned account. Requests without a valid token get 401.
 * - **Basic Auth**: credentials are re-checked here against
 *   [basicAuthCredentials]. A matched entry becomes either [CallerIdentity.User] when it has an
 *   authenticated user email or [CallerIdentity.Service] otherwise. A reverse proxy may consume
 *   `Authorization` while checking Basic auth; in that deployment, clients can send the same
 *   value in [BASIC_AUTH_HEADER]. Direct clients can use either header.
 *
 * @param enabled when false (local development only), verification is skipped entirely and every
 *   request is attributed to [devUserEmail]'s account instead.
 * @param devUserEmail the identity attributed to all requests while [enabled] is false.
 * @param verifier validates a forwarded access token and returns its verified email, or null.
 * @param basicAuthCredentials the configured service and user credentials accepted via HTTP Basic.
 * @param resolveUser maps a verified email to its provisioned account (the first request
 *   creates the user row). Injected so this plugin stays free of persistence dependencies.
 * @param resolveScope the visibility policy's answer for a caller, resolved here so it costs one
 *   lookup per request and every route gets it ready-made. Injected for the same reason as
 *   [resolveUser].
 */
fun Application.configureAuth(
    enabled: Boolean,
    devUserEmail: String,
    verifier: TokenVerifier,
    basicAuthCredentials: List<BasicAuthCredentials> = emptyList(),
    resolveUser: suspend (email: String) -> CallerIdentity.User,
    resolveScope: suspend (CallerIdentity) -> OwnerScope,
) {
    val contextFor: suspend (CallerIdentity) -> CallerContext = { CallerContext(it, resolveScope(it)) }

    if (!enabled) {
        logger.info("AUTH_ENABLED=false — token verification is OFF; every request is attributed to $devUserEmail")
    }

    intercept(ApplicationCallPipeline.Plugins) {
        val call = context
        val path = call.request.path()
        if (!path.startsWith("/api") || path.startsWith("/api/health")) {
            return@intercept
        }

        if (!enabled) {
            call.attributes.put(CallerContextKey, contextFor(resolveUser(devUserEmail)).copy(authDisabled = true))
            return@intercept
        }

        // Check the optional proxy-forwarded Basic header first; direct clients can use
        // Authorization when no proxy consumes it.
        val authHeader = call.request.headers[BASIC_AUTH_HEADER]
                      ?: call.request.headers[HttpHeaders.Authorization]
        if (authHeader != null && authHeader.startsWith("Basic ")) {
            val credentials = decodeBasicAuthCredentials(authHeader)
            if (credentials == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Malformed Basic auth credentials"))
                finish()
                return@intercept
            }
            val (reqUser, reqPassword) = credentials

            val matched = basicAuthCredentials.find { credential ->
                constantTimeEquals(reqUser, credential.username) &&
                constantTimeEquals(reqPassword, credential.password.reveal())
            }

            if (matched == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid Basic auth credentials"))
                finish()
                return@intercept
            }

            val identity = when (matched) {
                is BasicAuthCredentials.UserCredentials -> resolveUser(matched.email)
                is BasicAuthCredentials.ServiceCredentials -> CallerIdentity.Service(matched.serviceName)
            }
            call.attributes.put(CallerContextKey, contextFor(identity))
            return@intercept
        }

        val token = call.request.headers[ACCESS_TOKEN_HEADER]
        if (token == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ErrorResponse("Missing $ACCESS_TOKEN_HEADER header — provide a token through the configured authentication gateway"),
            )
            finish()
            return@intercept
        }

        val email = verifier.verify(token)
        if (email == null) {
            call.respond(
                HttpStatusCode.Unauthorized,
                ErrorResponse("Access token was rejected by token verifier"),
            )
            finish()
            return@intercept
        }

        call.attributes.put(CallerContextKey, contextFor(resolveUser(email)))
    }
}

/**
 * Compares two strings in constant time to prevent timing attacks.
 *
 * Both strings are hashed with SHA-256 first so the comparison always operates on
 * equal-length 32-byte arrays. MessageDigest.isEqual never short-circuits, so the
 * time taken is identical regardless of how many characters match.
 */
internal fun constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(
        MessageDigest.getInstance("SHA-256").digest(a.toByteArray()),
        MessageDigest.getInstance("SHA-256").digest(b.toByteArray()),
    )

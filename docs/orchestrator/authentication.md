# Orchestrator — Authentication Notes

## Authentication

The orchestrator can authenticate user and service callers using Google access tokens or
operator-configured HTTP Basic credentials. The backend verifies credentials and resolves a
`CallerContext` containing the caller identity and data-visibility scope.

| Caller type | Verification | Result |
|---|---|---|
| User | A configured Google access token is checked by the token verifier. | The verified email is resolved to a user account and its owner scope. |
| Service | HTTP Basic credentials are compared with configured service credentials. | The request is assigned a service identity and its permitted scope. |

Endpoints that create user-owned resources require a user identity; a service identity is not a
user. Health routes and non-API paths are exempt from the authentication plugin. When
`AUTH_ENABLED=false`, all API requests are attributed to `DEV_USER_EMAIL`; this mode is for local
development only and must not be used to expose the service to an untrusted network.

### Trusted authentication gateway

When Google authentication is enabled, a trusted gateway must authenticate the user and forward
the access token in `X-Auth-Request-Access-Token`. The backend verifies that token; it does not
trust a forwarded email address. Configure the gateway to remove caller-supplied copies of this
header before setting its own value, and prevent unauthenticated direct access to the service.

The authentication header is not a substitute for an authorization policy. Google token
verification establishes an identity; the application's owner-scope rules determine what that
identity may access. A public deployment must configure and review both layers.

### Configuring Basic credentials

Supply Basic-auth credentials through the operator's secret-management mechanism or an ignored
local secret-properties file. The service supports a TeamCity worker identity and a separate
TeamCity webhook identity; both are optional, and no credentials are included in this repository.
Use distinct, strong values for each purpose and avoid placing them in command history, source,
or build logs. Adding other callers requires an explicit identity and authorization decision in
the server configuration.

### Security boundary

The source snapshot does not configure a trusted gateway, account allow-list, production
authorization policy, or secret store. Google token verification alone does not determine who may
start or control jobs. Authentication-disabled mode is for local development only; review
authentication, authorization, network access, and health-route exposure before operating a
service for other users.

Fallback run credentials configured on the server (`LITELLM_API_KEY`, `YOUTRACK_TOKEN`,
`GITHUB_TOKEN`) are available to every caller the server accepts, and the LiteLLM and YouTrack
ones are not tied to a destination: a caller can choose the URL they are used with. See
[local development](local_development.md) for details, and do not configure them on a service
that untrusted callers can reach.

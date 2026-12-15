package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.util.getDockerHubToken
import org.jetbrains.research.benchmark.assistant.util.getDockerHubUsername

/**
 * A credential the init script reads from its environment. Its [name] is the variable the init script gets, and the
 * one the generated scripts read through [shell]; [aliases] are other spellings a Dockerfile or another tool may use,
 * which the committed image must not carry either. A secret's value is looked for in the bake container's files before
 * the commit; an identity, such as a username, is not.
 */
class CredentialDefinition(val name: String, val aliases: Set<String> = emptySet(), val secret: Boolean = true) {
    /** The variable as a generated script reads it, `$NAME`; the value only exists when the script runs. */
    val shell get() = "\$$name"

    val allNames get() = aliases + name
}

/** Where one or more credentials come from, read once per bake. A missing value is empty, and its login is skipped. */
class CredentialSource(val provides: List<CredentialDefinition>, val load: () -> Map<CredentialDefinition, String>)

object Credentials {
    // The agent's container gets the username as DOCKERHUB_USERNAME.
    val DOCKER_HUB_USERNAME = CredentialDefinition("DOCKER_HUB_USERNAME", aliases = setOf("DOCKERHUB_USERNAME"), secret = false)
    val DOCKER_HUB_TOKEN = CredentialDefinition(
        "DOCKER_HUB_TOKEN",
        aliases = setOf("DOCKER_HUB_PASSWORD", "DOCKERHUB_TOKEN", "DOCKERHUB_PASSWORD"),
    )

    private val dockerHub = CredentialSource(listOf(DOCKER_HUB_USERNAME, DOCKER_HUB_TOKEN)) {
        mapOf(
            DOCKER_HUB_USERNAME to runCatching { getDockerHubUsername() }.getOrDefault(""),
            DOCKER_HUB_TOKEN to runCatching { getDockerHubToken() }.getOrDefault(""),
        )
    }

    val catalog = CredentialCatalog(listOf(dockerHub))
}

/**
 * Every credential the bake knows, and where each comes from. Adding one here is all the bake needs to check it. A
 * source that returns a credential it does not declare, or a value for a credential the catalog does not know, is a
 * mistake that would otherwise drop the credential from the init script and both checks without a word, so it fails.
 * The errors name credentials, never values.
 */
class CredentialCatalog(private val sources: List<CredentialSource>) {
    val definitions: List<CredentialDefinition> = sources.flatMap { it.provides }

    init {
        val duplicates = definitions.groupBy { it.name }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Credentials declared more than once: $duplicates" }
    }

    /** Every name and alias, whether this bake has a value for it or not: a Dockerfile can set any of them. */
    val allNames: Set<String> get() = definitions.flatMapTo(mutableSetOf()) { it.allNames }

    /** Reads each source once. */
    fun resolve(): BakeCredentials = withValues(
        sources.fold(emptyMap()) { values, source ->
            val loaded = source.load()
            val undeclared = loaded.keys - source.provides.toSet()
            require(undeclared.isEmpty()) { "A credential source returned credentials it does not declare: ${undeclared.map { it.name }}" }
            values + loaded
        }
    )

    /** A credential without a value is empty. */
    fun withValues(values: Map<CredentialDefinition, String>): BakeCredentials {
        val unknown = values.keys - definitions.toSet()
        require(unknown.isEmpty()) { "Values for credentials the catalog does not know: ${unknown.map { it.name }}" }
        return BakeCredentials(definitions.associateWith { values[it].orEmpty() })
    }
}

/**
 * The values of one bake. The init script gets them, passed only to the process that runs it, never to the
 * container. Not a data class, so that no `toString` prints them.
 */
class BakeCredentials internal constructor(private val values: Map<CredentialDefinition, String>) {
    internal fun asEnvironment(): Map<String, String> = values.mapKeys { (definition, _) -> definition.name }

    /** The value of [definition], empty when this bake has none. */
    internal operator fun get(definition: CredentialDefinition): String = values[definition].orEmpty()

    internal fun secrets(): Map<String, String> =
        values.filterKeys { it.secret }.mapKeys { (definition, _) -> definition.name }
}

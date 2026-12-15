package org.jetbrains.research.benchmark.assistant.docker.content

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class CredentialCatalogTest {

    private val username = CredentialDefinition("REGISTRY_USER", secret = false)
    private val token = CredentialDefinition("REGISTRY_TOKEN", aliases = setOf("REGISTRY_PASSWORD"))

    @Test
    fun `reads a source once for all the credentials it provides`() {
        var loads = 0
        val catalog = CredentialCatalog(listOf(CredentialSource(listOf(username, token)) { loads++; mapOf(username to "user", token to "secret") }))

        catalog.resolve()

        assertEquals(1, loads)
    }

    @Test
    fun `the init script gets every credential under its own name, and no alias`() {
        val credentials = catalog().withValues(mapOf(username to "user", token to "secret"))

        assertEquals(mapOf("REGISTRY_USER" to "user", "REGISTRY_TOKEN" to "secret"), credentials.asEnvironment())
    }

    @Test
    fun `a credential the source does not have is passed empty, so its login is skipped`() {
        val credentials = CredentialCatalog(listOf(CredentialSource(listOf(username, token)) { mapOf(username to "user") })).resolve()

        assertEquals(mapOf("REGISTRY_USER" to "user", "REGISTRY_TOKEN" to ""), credentials.asEnvironment())
    }

    @Test
    fun `only secrets are scanned for, not identities`() {
        val credentials = catalog().withValues(mapOf(username to "user", token to "secret"))

        assertEquals(mapOf("REGISTRY_TOKEN" to "secret"), credentials.secrets())
    }

    @Test
    fun `the image check knows every name and alias, with or without a value`() {
        assertEquals(setOf("REGISTRY_USER", "REGISTRY_TOKEN", "REGISTRY_PASSWORD"), catalog().allNames)
    }

    @Test
    fun `a new definition is a secret unless it says otherwise`() {
        assertEquals(true, CredentialDefinition("ANOTHER_TOKEN").secret)
    }

    @Test
    fun `a source that returns a credential it does not declare fails, naming it but not its value`() {
        val forgotten = CredentialDefinition("FORGOTTEN_TOKEN")
        val catalog = CredentialCatalog(listOf(CredentialSource(listOf(token)) { mapOf(token to "secret", forgotten to "forgotten-value") }))

        val failure = assertFailsWith<IllegalArgumentException> { catalog.resolve() }

        assertEquals("A credential source returned credentials it does not declare: [FORGOTTEN_TOKEN]", failure.message)
        assertFalse("forgotten-value" in failure.message.orEmpty())
    }

    @Test
    fun `a value for a credential the catalog does not know fails`() {
        val failure = assertFailsWith<IllegalArgumentException> { catalog().withValues(mapOf(CredentialDefinition("UNKNOWN_TOKEN") to "value")) }

        assertEquals("Values for credentials the catalog does not know: [UNKNOWN_TOKEN]", failure.message)
    }

    @Test
    fun `a credential declared twice fails`() {
        val failure = assertFailsWith<IllegalArgumentException> {
            CredentialCatalog(listOf(CredentialSource(listOf(token)) { emptyMap() }, CredentialSource(listOf(CredentialDefinition("REGISTRY_TOKEN"))) { emptyMap() }))
        }

        assertEquals("Credentials declared more than once: [REGISTRY_TOKEN]", failure.message)
    }

    private fun catalog() = CredentialCatalog(listOf(CredentialSource(listOf(username, token)) { emptyMap() }))
}

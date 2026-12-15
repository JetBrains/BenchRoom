package org.jetbrains.research.benchmark.assistant.docker.action

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.forUrl
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitFetchStepsTest {

    private val credential = GitCredentialConfig("git.example.com", usernameEnv = "GIT_USER", passwordEnv = "GIT_TOKEN")

    @Test
    fun `a checkout fetches from the task's URL, not from the image's origin`() {
        val fetch = ContainerAction.Checkout("abc123", "ssh://git@git.example.com/repo.git").steps().first()

        assertContains(fetch.command, "git fetch --no-tags ssh://git@git.example.com/repo.git abc123")
        assertTrue(fetch.needsSshAgent)
        assertNull(fetch.gitCredential)
    }

    @Test
    fun `a checkout recorded without a URL still fetches from origin`() {
        assertContains(ContainerAction.Checkout("abc123").steps().first().command, "fetch --no-tags origin abc123")
    }

    @Test
    fun `a checkout fetches only a commit the image lacks, up to three times`() {
        val command = ContainerAction.Checkout("abc123", "https://git.example.com/repo.git").steps().first().command

        assertTrue(command.startsWith("git cat-file -e abc123^{commit} 2>/dev/null || "), command)
        assertContains(command, "for i in \$(seq 1 $FETCH_TRIES)")
        assertContains(command, "sleep $FETCH_RETRY_DELAY_SECONDS")
        assertEquals(3, FETCH_TRIES)
    }

    @Test
    fun `fetching and checking out are separate steps that both must succeed`() {
        val steps = ContainerAction.Checkout("abc123", "https://git.example.com/repo.git").steps()

        assertEquals(2, steps.size)
        assertTrue(steps.all { it.mustSucceed })
        assertEquals("git checkout -f -q --detach abc123 && git clean -fdq", steps[1].command)
    }

    @Test
    fun `with a credential the fetch names its variables, for its host only, and not the SSH agent`() {
        val fetch = ContainerAction.Checkout("abc123", "https://git.example.com/repo.git", credential).steps().first()

        assertContains(fetch.command, "git -c credential.helper= -c 'credential.https://git.example.com.helper=!f() {")
        assertContains(fetch.command, "echo \"username=\$GIT_USER\"; echo \"password=\$GIT_TOKEN\"")
        assertContains(fetch.command, "fetch --no-tags https://git.example.com/repo.git abc123")
        assertFalse(fetch.needsSshAgent)
        assertEquals(credential, fetch.gitCredential)
    }

    @Test
    fun `a clone uses the credential the same way`() {
        val fetch = ContainerAction.Clone("https://git.example.com/repo.git", "abc123", credential).steps().single { "fetch" in it.command }

        assertContains(fetch.command, "credential.https://git.example.com.helper=")
        assertContains(fetch.command, "fetch --depth 1 origin abc123")
        assertFalse(fetch.needsSshAgent)
    }

    @Test
    fun `the build secrets are the variables of every credential used`() {
        val actions = listOf(
            ContainerAction.Checkout("abc123", "https://git.example.com/repo.git", credential),
            ContainerAction.Run("ls", "/"),
        )
        assertEquals(listOf("GIT_USER", "GIT_TOKEN"), actions.gitCredentialEnv())
        assertEquals(emptyList(), listOf(ContainerAction.Checkout("abc123")).gitCredentialEnv())
    }

    @Test
    fun `a credential applies to HTTPS URLs of its host and port only`() {
        assertTrue(credential.appliesTo("https://git.example.com/repo.git"))
        assertTrue(credential.appliesTo("HTTPS://GIT.example.com/repo.git"))
        assertTrue(credential.appliesTo("https://user@git.example.com/repo.git"))
        assertFalse(credential.appliesTo("http://git.example.com/repo.git"), "never over plain HTTP")
        assertFalse(credential.appliesTo("ssh://git@git.example.com/repo.git"))
        assertFalse(credential.appliesTo("git@git.example.com:repo.git"))
        assertFalse(credential.appliesTo("https://git.example.com:8443/repo.git"), "git matches the port too")
        assertFalse(credential.appliesTo("https://other.example.com/repo.git"))
        assertTrue(credential.copy(host = "git.example.com:8443").appliesTo("https://git.example.com:8443/repo.git"))
        assertEquals(credential, listOf(credential).forUrl("https://git.example.com/x.git"))
        assertNull(listOf(credential).forUrl("https://github.com/x.git"))
    }

    @Test
    fun `names that would break the shell command are rejected`() {
        assertThrows<IllegalArgumentException> { GitCredentialConfig("git.example.com; rm", "GIT_USER", "GIT_TOKEN") }
        assertThrows<IllegalArgumentException> { GitCredentialConfig("git.example.com", "GIT USER", "GIT_TOKEN") }
        assertThrows<IllegalArgumentException> { GitCredentialConfig("git.example.com", "GIT_USER", "\$(id)") }
    }
}

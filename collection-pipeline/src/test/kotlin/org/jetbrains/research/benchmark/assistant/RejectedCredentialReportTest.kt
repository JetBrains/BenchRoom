package org.jetbrains.research.benchmark.assistant

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class RejectedCredentialReportTest {

    private val rejection = CredentialRejectedException("GitHub rejected the GitHub token (GITHUB_TOKEN)")

    @Test
    fun `a rejected credential is recorded as how the build ended`() = runTest {
        val client = orchestratorClient()

        val thrown = assertFailsWith<CredentialRejectedException> {
            reportingRejectedCredential(BUILD, { client }) { throw rejection }
        }

        assertSame(rejection, thrown)
        coVerify(exactly = 1) { client.updateBuildStatus(BUILD, BuildState.FINISHED, rejection.message) }
    }

    @Test
    fun `any other failure is left to TeamCity`() = runTest {
        val client = orchestratorClient()

        assertFailsWith<IllegalStateException> {
            reportingRejectedCredential(BUILD, { client }) { error("disk full") }
        }

        coVerify(exactly = 0) { client.updateBuildStatus(any(), any(), any()) }
    }

    @Test
    fun `a local run has no build to report to`() = runTest {
        val thrown = assertFailsWith<CredentialRejectedException> {
            reportingRejectedCredential(buildId = null, { error("a local run must not reach the orchestrator") }) {
                throw rejection
            }
        }

        assertSame(rejection, thrown)
    }

    @Test
    fun `a failed report still fails the build with the rejection`() = runTest {
        val client = mockk<OrchestratorHttpClient> {
            coEvery { updateBuildStatus(any(), any(), any()) } throws IOException("orchestrator unreachable")
        }

        val thrown = assertFailsWith<CredentialRejectedException> {
            reportingRejectedCredential(BUILD, { client }) { throw rejection }
        }

        assertSame(rejection, thrown)
    }

    private fun orchestratorClient() = mockk<OrchestratorHttpClient> {
        coEvery { updateBuildStatus(any(), any(), any()) } returns true
    }

    private companion object {
        const val BUILD = "12345"
    }
}

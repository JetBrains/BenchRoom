package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class YouTrackIssueServiceTest {

    val service = YouTrackIssueService("https://youtrack.example.invalid")

    @Test
    fun `can detect standalone issue reference`() = runTest {
        assertEquals(setOf("PROJ-6262"), service.extractResolvingIssueReferences("PROJ-6262"))
    }

    @Test
    fun `can detect standalone issue reference in another project`() = runTest {
        assertEquals(setOf("APP-76387"), service.extractResolvingIssueReferences("fixes APP-76387"))
    }

    @Test
    fun `can detect issue reference in text`() = runTest {
        assertEquals(setOf("PROJ-6262"), service.extractResolvingIssueReferences("Resolves PROJ-6262"))
    }

    @Test
    fun `can detect multiple issue references`() = runTest {
        assertEquals(
            setOf("PROJ-6262", "PROJ-6263"),
            service.extractResolvingIssueReferences("Resolves PROJ-6262, PROJ-6263")
        )
    }

    @Test
    fun `can detect issue references in branch name`() = runTest {
        assertEquals(
            setOf("proj-8372"),
            service.extractResolvingIssueReferences("feature/proj-8372-update")
        )
    }
}
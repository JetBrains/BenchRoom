package org.jetbrains.research.benchmark.assistant.vcs

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotAlreadyInDatasetFilterTest {

    private val collectedPR = SWETaskBuilder.factory(PRIdentifier("fasterxml", "jackson-core", 1172))
    private val collectedCommit = SWETaskBuilder.factory(dummyCommit(sha = "abcdefg0123456"))

    private val dataset = DatasetMembership { it == collectedPR.instanceId || it == collectedCommit.instanceId }

    private val prFilter = NotAlreadyInDatasetFilter(dataset, PullRequest::taskInstanceId)
    private val commitFilter = NotAlreadyInDatasetFilter(dataset, Commit::taskInstanceId)

    @Test
    fun `rejects a PR whose task the dataset already holds`() = runTest {
        assertFalse(prFilter.validate(dummyPullRequest(owner = "fasterxml", repo = "jackson-core", number = 1172)))
    }

    @Test
    fun `accepts a PR the dataset does not hold`() = runTest {
        assertTrue(prFilter.validate(dummyPullRequest(owner = "fasterxml", repo = "jackson-core", number = 123)))
    }

    @Test
    fun `accepts a PR with the same number in another repository`() = runTest {
        assertTrue(prFilter.validate(dummyPullRequest(owner = "fasterxml_new_owner", repo = "jackson-core", number = 1172)))
    }

    @Test
    fun `rejects a commit whose task the dataset already holds`() = runTest {
        assertFalse(commitFilter.validate(dummyCommit(sha = "abcdefg0123456")))
    }

    @Test
    fun `accepts a commit the dataset does not hold`() = runTest {
        assertTrue(commitFilter.validate(dummyCommit(sha = "9999999999")))
    }

    @Test
    fun `accepts a commit with the same sha in another repository`() = runTest {
        assertTrue(commitFilter.validate(dummyCommit(owner = "other", sha = "abcdefg0123456")))
    }
}

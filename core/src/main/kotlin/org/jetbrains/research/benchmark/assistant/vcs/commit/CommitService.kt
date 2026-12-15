package org.jetbrains.research.benchmark.assistant.vcs.commit

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch

interface CommitService {

    suspend fun getFilePatches(commit: Commit): List<FilePatch>

    suspend fun getDiffs(commit: Commit): String

    /**
     * Checks whether a specific commit is present in a given branch of a repository.
     *
     * @param commit The commit to check.
     * @param branch The name of the branch to check.
     * @return `true` if the commit is in the specified branch, `false` otherwise.
     */
    suspend fun isInBranch(
        commit: Commit,
        branch: String
    ): Boolean

    /**
     * Returns list of Commit for the given query
     *
     * Example of usage:
     *   - query="<issue number>" to get all the commits containing this issue number
     *   - query="<commit sha>" to get the commit or empty list if commit is unreachable
     */
    suspend fun getCommits(owner: String, repo: String, query: String): List<Commit>

    /**
     * Retrieves the list of pull request numbers associated with a given commit SHA.
     *
     * @param commit The commit for which to retrieve pull requests.
     * @return A list of pull request numbers associated with the commit.
     */
    suspend fun getPullRequestsNumbers(commit: Commit): List<Int>
}
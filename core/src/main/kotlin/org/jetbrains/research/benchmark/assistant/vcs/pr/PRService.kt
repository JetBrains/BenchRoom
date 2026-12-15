package org.jetbrains.research.benchmark.assistant.vcs.pr

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment

interface PRService {

    /**
     * Retrieves the context of a specific pull request from a repository.
     *
     * @param prId The identifier of the pull request to retrieve the context for.
     * @return An instance of [PullRequestExtended], which contains detailed information
     *         about the specified repo and pull request, including title, body, creation date, URL, related issues, and
     *         commits.
     */
    suspend fun getPRContext(prId: PRIdentifier): PullRequestExtended

    /**
     * Fetches comments from a specified pull request of a GitHub repository.
     * Filters out comments created by bots or those performed via GitHub apps.
     *
     * The method retrieves JSON data from the GitHub API endpoint corresponding to pull request comments
     * and processes it to exclude comments based on predefined conditions such as being associated with bots.
     *
     * @param prId the identifier of the pull request within the repository.
     * @return a list of [Comment] representing the filtered comments, or an empty list if no comments meet the criteria.
     */
    suspend fun getPRComments(prId: PRIdentifier): List<Comment>


    /**
     * Retrieves the diff string for a specified pull request from a GitHub repository.
     *
     * This function fetches the GitHub pull request diff data by sending a request
     * using the `restAPIRequest` function and processes the response as plain text.
     *
     * @param prId The identifier of the GitHub pull request.
     * @return A string containing the diff data for the specified pull request.
     */
    suspend fun getDiffs(prId: PRIdentifier): String

    /**
     * Retrieves a list of files changed in a GitHub pull request.
     *
     * This function extracts file changes from a GitHub pull request by parsing the diff data.
     * If the files are already cached for the current pull request, the cached data is returned.
     * If an error occurs during the operation, an empty list is returned.
     *
     * @param prId The identifier of the GitHub pull request.
     * @return A list of `FilePatch` representing the altered files in the pull request, or an empty list if an error occurs or no files are changed.
     */
    suspend fun getFilePatches(prId: PRIdentifier): List<FilePatch>
}

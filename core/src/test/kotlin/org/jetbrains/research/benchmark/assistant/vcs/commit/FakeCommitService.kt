package org.jetbrains.research.benchmark.assistant.vcs.commit

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch

class FakeCommitService: CommitService {
    private val diffsMap = mutableMapOf<Commit, String>()
    private val commits = mutableListOf<Commit>()

    override suspend fun getFilePatches(commit: Commit): List<FilePatch> {
        TODO("Not yet implemented")
    }

    override suspend fun getDiffs(commit: Commit): String {
        return diffsMap[commit] ?: "Commit ${commit.sha} not found"
    }

    override suspend fun isInBranch(
        commit: Commit,
        branch: String
    ): Boolean {
        TODO("Not yet implemented")
    }


    override suspend fun getCommits(owner: String, repo: String, query: String): List<Commit> {
        return commits.filter {
            it.repoOwner == owner && it.repoName == repo &&
                (it.sha == query || it.message.contains(query))
        }
    }

    fun setDiffs(commit: Commit, diffs: String) {
        diffsMap[commit] = diffs
    }

    fun addCommit(commit: Commit) {
        commits.add(commit)
    }

    override suspend fun getPullRequestsNumbers(commit: Commit): List<Int> {
        return emptyList()
    }
}
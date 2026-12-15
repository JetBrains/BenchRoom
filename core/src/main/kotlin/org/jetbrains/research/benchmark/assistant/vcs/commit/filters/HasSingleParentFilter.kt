package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit

class HasSingleParentFilter : CommitFilter() {
    override suspend fun validate(item: Commit): Boolean {
        if (item.parentHashes.isEmpty()) {
            item.logger.warning { "commit ${item.sha} has no parents" }
            return false
        }
        if (item.parentHashes.size > 1) {
            item.logger.warning { "commit ${item.sha} has multiple parents" }
            return false
        }
        return true
    }

}
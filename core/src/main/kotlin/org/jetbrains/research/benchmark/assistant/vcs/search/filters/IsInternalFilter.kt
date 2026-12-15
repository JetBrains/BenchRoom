package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class IsInternalFilter(
    val repoService: RepoService,
) : RepositoryFilter() {

    override fun getGraphQLFilter(): Pair<String, String> = Pair("is", "internal")

    override suspend fun validate(item: Repository): Boolean {
        if (!repoService.supportsGraphQL) {
            throw GraphQLNotSupportedException("Internal repository filtering via GraphQL is not supported by this VCS provider")
        }
        return true
    }
}

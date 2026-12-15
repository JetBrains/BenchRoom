package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class TopicsFilter(
    val topic: String,
    val repoService: RepoService,
) : RepositoryFilter() {

    override fun getGraphQLFilter(): Pair<String, String>? {
        if (topic.isBlank()) {return null}
        return Pair("topic", topic)
    }

    override suspend fun validate(item: Repository): Boolean {
        if (!repoService.supportsGraphQL) throw GraphQLNotSupportedException("Topic filtering via GraphQL is not supported by this VCS provider")
        return true
    }
}
package org.jetbrains.research.benchmark.assistant.vcs.provider.github.query

internal object GraphQLQuery {
    /**
     * Constructs a GraphQL query to search for repositories on GitHub based on various parameters.
     *
     * @param filters Filters to apply when searching repositories, already rendered as `key:value` pairs.
     * @param first The number of repositories to fetch in the first query. Defaults to 100.
     * @param afterCursor The cursor for pagination, indicating the starting point for the next set of results. Can be null for the initial query.
     * @return A string representing the constructed GraphQL query.
     */
    fun searchRepositories(
        filters: List<Pair<String, String>> = emptyList(),
        first: Int = 100,
        afterCursor: String? = null,
    ): String {
        val template = QueryTemplateLoader.loadTemplate("search_repos")
        val filterString: String = filters.joinToString(" ", transform = { "${it.first}:${it.second}" })
        val afterClause = afterCursor?.let { "after: \"$it\"" } ?: ""
        return QueryTemplateLoader.renderTemplate(template, mapOf(
            "filters" to filterString,
            "first" to first.toString(),
            "afterClause" to afterClause,
        ))
    }

    fun listMergedPRs(
        owner: String,
        name: String,
        afterCursor: String? = null,
        ): String {
        val template = QueryTemplateLoader.loadTemplate("list_merged_prs")
        val afterClause = afterCursor?.let { "after: \"$it\"," } ?: ""
        return QueryTemplateLoader.renderTemplate(template, mapOf(
            "owner" to owner,
            "name" to name,
            "afterClause" to afterClause,
        ))
    }

    /**
     * Builds a GraphQL query string for retrieving the overview of a specific pull request.
     *
     * @param owner The repository owner's username or organization name.
     * @param name The name of the repository.
     * @param prNumber The number of the pull request for which the overview query is being generated.
     * @return A string containing the rendered GraphQL query with placeholders replaced by the provided values.
     */
    fun getPrContextQuery(
        owner: String,
        name: String,
        prNumber: Int
    ): String {
        val template = QueryTemplateLoader.loadTemplate("get_pr_context")
        return QueryTemplateLoader.renderTemplate(
            template,
            mapOf(
                "owner" to owner,
                "name" to name,
                "prNumber" to prNumber.toString()
            )
        )
    }

    /**
     * Builds a GraphQL query that fetches a single GitHub repository by `owner` and `name`.
     * The selected fields mirror those used in repository search to keep models consistent.
     */
    fun getRepository(owner: String, name: String): String {
        val template = QueryTemplateLoader.loadTemplate("get_repository")
        return QueryTemplateLoader.renderTemplate(
            template,
            mapOf(
                "owner" to owner,
                "name" to name,
            )
        )
    }

    /**
     * Builds a GraphQL query to list commits from a repository.
     *
     * @param owner The repository owner's username or organization name.
     * @param name The name of the repository.
     * @param afterCursor The cursor for pagination.
     * @return A string containing the rendered GraphQL query.
     */
    fun listCommits(
        owner: String,
        name: String,
        afterCursor: String? = null,
    ): String {
        val template = QueryTemplateLoader.loadTemplate("list_commits")
        val afterClause = afterCursor?.let { "after: \"$it\"," } ?: ""
        return QueryTemplateLoader.renderTemplate(template, mapOf(
            "owner" to owner,
            "name" to name,
            "afterClause" to afterClause,
        ))
    }
}
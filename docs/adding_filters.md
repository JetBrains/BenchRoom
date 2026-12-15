# Adding filters

To implement a new Repository or PR filter, follow the following steps:

1. Provide a new child implementation of the [`RepositoryFilter` class](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/vcs/search/filters/RepositoryFilter.kt), the [`PullRequestFilter` class](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/vcs/pr/filters/PullRequestFilter.kt) or the [`CommitFilter` class](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/vcs/commit/filters/CommitFilter.kt)
2. Add the new filter to the configuration in the configuration class (For example [PRSearchConfig.kt](../collection-pipeline/src/main/kotlin/org/jetbrains/research/benchmark/assistant/config/PRSearchConfig.kt))
3. Add the new filter to the respective config file as well (For example [prsearch.json](../collection-pipeline/src/main/resources/config/default/prsearch.json))
4. Run the collection pipeline tests to check if you broke any other configuration files
5. Update the documentation in `collection-pipeline-config.md`
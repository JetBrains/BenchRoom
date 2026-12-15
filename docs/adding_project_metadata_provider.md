# Adding a ProjectMetadataProvider
You can implement a new ProjectMetadataProvider to add functionality for searching dependencies for a new build system.

1. Implement a new [`ProjectMetadataProvider`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/vcs/repository/metadata/ProjectMetadataProvider.kt) instance
2. Add a build system and factory method to `ProjectMetadataProvider.kt`
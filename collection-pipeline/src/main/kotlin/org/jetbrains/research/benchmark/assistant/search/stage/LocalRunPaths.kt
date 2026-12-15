package org.jetbrains.research.benchmark.assistant.search.stage

import java.nio.file.Path

enum class StageDataSlot {
    REPOSITORIES,
    PRS,
    COMMITS,
    TASK_INSTANCES,
    EXECUTION_VALIDATED,
    DOCKERFILE_VALIDATED,
}

/** Where a local run keeps its files: the queues of the search and validation stages, and the search's cursors. */
object LocalRunPaths {
    val slotPaths: Map<StageDataSlot, Path> = mapOf(
        StageDataSlot.REPOSITORIES to Path.of("build/cache/repositories.json"),
        StageDataSlot.PRS to Path.of("build/cache/prs.json"),
        StageDataSlot.COMMITS to Path.of("build/cache/commits.json"),
        StageDataSlot.TASK_INSTANCES to Path.of("build/cache/task-instances.json"),
        StageDataSlot.EXECUTION_VALIDATED to Path.of("build/cache/execution-validated.json"),
        StageDataSlot.DOCKERFILE_VALIDATED to Path.of("build/cache/dockerfile-validated.json"),
    )

    val REPO_CURSOR: Path = Path.of("build/cache/cursor/repo_cursor.json")
    val PR_CURSORS: Path = Path.of("build/cache/cursor/pr_cursors.json")
    val COMMIT_CURSORS: Path = Path.of("build/cache/cursor/commit_cursors.json")
}

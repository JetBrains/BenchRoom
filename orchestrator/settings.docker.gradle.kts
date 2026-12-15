// Settings file used only by the orchestrator Docker build.
//
// It mirrors `pluginManagement` from the repo-root `settings.gradle.kts` so that
// plugin resolution stays consistent, but includes only the modules whose
// sources are copied into the Docker build context (:common and :orchestrator).
pluginManagement {
    repositories {
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}
rootProject.name = "BenchRoom"
include("common")
include("orchestrator")

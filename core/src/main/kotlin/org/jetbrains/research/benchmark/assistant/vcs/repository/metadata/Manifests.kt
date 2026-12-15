package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

/**
 * Dependency-manifest file paths per ecosystem, used both to detect a project's type
 * (see [ProjectMetadataProvider.buildSystemCandidateFiles]) and to know which files to scan when
 * searching for a dependency by regex.
 *
 * These are the single source of truth for manifest locations; repository-search presets reference
 * them directly instead of duplicating the lists.
 *
 * Paths are matched by suffix (e.g. `pom.xml` matches `module/pom.xml`), so multi-segment entries
 * such as `requirements/base.txt` stay precise.
 */

val MAVEN_MANIFESTS: List<String> = listOf("pom.xml")

val GRADLE_MANIFESTS: List<String> = listOf(
    "build.gradle",
    "build.gradle.kts",
    "settings.gradle",
    "settings.gradle.kts",
    "gradle.properties",
    "gradle/libs.versions.toml",
)

/** Combined Maven + Gradle manifests, for callers that treat the JVM as a single ecosystem. */
val JVM_MANIFESTS: List<String> = MAVEN_MANIFESTS + GRADLE_MANIFESTS

val PYTHON_MANIFESTS: List<String> = listOf(
    // Root manifests (build backends / pip / Poetry / Pipenv)
    "pyproject.toml", "setup.py", "setup.cfg", "Pipfile",
    // Flat requirements / constraints files
    "requirements.txt", "constraints.txt",
    "requirements-dev.txt", "requirements-test.txt", "requirements-prod.txt",
    "requirements-base.txt", "requirements-common.txt",
    // Split requirements under a requirements/ directory (multi-segment suffixes keep the
    // match precise; the depth cap keeps such files to root-level requirements/ dirs)
    "requirements/base.txt", "requirements/main.txt", "requirements/common.txt",
    "requirements/prod.txt", "requirements/production.txt",
    "requirements/dev.txt", "requirements/development.txt", "requirements/local.txt",
    "requirements/test.txt", "requirements/ci.txt",
)

val CSHARP_MANIFESTS: List<String> = listOf(".csproj", "packages.config", "Directory.Packages.props")

val NODE_MANIFESTS: List<String> = listOf("package.json")

val GO_MANIFESTS: List<String> = listOf("go.mod", "go.sum")

val RUBY_MANIFESTS: List<String> = listOf("Gemfile", "Gemfile.lock", ".gemspec")

val PHP_MANIFESTS: List<String> = listOf("composer.json", "composer.lock")

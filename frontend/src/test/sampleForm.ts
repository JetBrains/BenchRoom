import { DEFAULT_JIRA_URL, MOUNT_CATALOG, REGISTRY_TARGETS, type ConfigForm, type FilterMap } from "../lib/config";

/**
 * A complete form for tests to start from: Kotlin repositories on GitHub. Not the default preset, which the
 * backend serves from its preset files. A new object each call, so a test can change it freely.
 */
export function sampleForm(): ConfigForm {
  return {
    name: "",
    description: "",
    main: {
      code_change_type: "PR",
      code_change_cutoff_months: 24,
      vcs: "GITHUB",
      issue_system: "GITHUB",
      youtrack_url: "",
      jira_url: DEFAULT_JIRA_URL,
    },
    repo_search: repoFilters(),
    pr_search: changeFilters(),
    commit_search: { ...changeFilters(), has_single_parent_filter: { enabled: true } },
    fetch_version: false,
    validation: {
      clone_method: "SSH",
      validation_strategy: "SWE_BENCH",
      max_docker_repair_attempts: 3,
      push_images: true,
      ...REGISTRY_TARGETS.GAR,
      image_tag: "latest",
      cache_housekeeping: null,
      agent_profile: "STANDARD",
      execution_timeout_minutes: null,
    },
    docker: {
      dockerfile_directory: "docker/jvm/",
      docker_image_tag: "benchmark-agent-env-jvm",
      agent_explanation:
        "The docker container already has Java, Kotlin, Gradle and Maven installed. SDKMAN is available to install or switch SDKs.",
      build_platform: "",
      mounts: ["gradle-dists", "gradle-caches", "m2"].map((v) => {
        const m = MOUNT_CATALOG.find((c) => c.v === v)!;
        return { machine_path: m.machine_path, container_path: m.container_path, create_if_not_exists: true };
      }),
      post_clone_script: "",
      is_docker_in_docker: false,
      repository_in_image: false,
      env_passthrough: [],
      skip_container_validation: false,
      bazel_testlogs: null,
      git_credentials: [],
    },
    languageSuggestions: { committed: "Kotlin", applied: "Kotlin", initial: "Kotlin" },
  };
}

function repoFilters(): FilterMap {
  return {
    language_filter: { enabled: true, language: "Kotlin" },
    english_language_filter: { enabled: true },
    star_count_filter: { enabled: true, min_stars: 100, max_stars: null },
    is_archived_filter: { enabled: true },
    contains_file_filter: { enabled: true, contains_all_files: ["build.gradle.kts"], contains_at_least_one_files: [] },
    has_dependency_filter: { enabled: false, has_all_dependencies: [], has_at_least_one_dependencies: [] },
    has_parent_dependency_filter: { enabled: false, has_at_least_one_parent_dependencies: [] },
    test_file_count_filter: { enabled: true, min_test_files: 1 },
    has_recent_commit_filter: { enabled: true },
    has_recent_issue_resolving_merged_pr_filter: { enabled: true },
    production_code_filter: { enabled: true },
    topic_filter: { enabled: false, topic: "security" },
    is_internal_filter: { enabled: false },
    file_content_matches_filter: {
      enabled: false,
      file_path_suffixes: ["build.gradle.kts", "build.gradle"],
      required_groups: [],
      max_files_to_read: 20,
      max_depth: 2,
    },
  };
}

function changeFilters(): FilterMap {
  return {
    complexity_filter: { enabled: true, max_files: 30 },
    has_code_file_filter: { enabled: true, file_extensions: [".kt", ".kts"] },
    has_test_file_filter: { enabled: true, file_extensions: [".kt", ".kts"] },
    issue_resolving_filter: { enabled: true },
    fully_resolves_issue_filter: { enabled: false },
    test_updated_apis_filter: { enabled: false },
    ai_diff_filter: { enabled: false, prompt: "", model: "" },
  };
}

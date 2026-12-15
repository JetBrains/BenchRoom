import { describe, expect, it } from "vitest";
import type { Preset } from "../api/types";
import {
  buildForm,
  buildPayload,
  COMMIT_FILTERS,
  describeConfig,
  fileOnlyDockerRows,
  filterConfigError,
  filterNeedsAttention,
  filtersFor,
  formLanguage,
  languageReview,
  groupsProblem,
  paramProblem,
  isEmptyParam,
  enabledCount,
  PR_FILTERS,
  presetSummary,
  REPO_FILTERS,
  searchRunConfig,
  validationRunConfig,
  VCS_IDS,
  withFilterCommit,
  withFilterPatch,
  withLanguageSuggestions,
  type ConfigForm,
} from "./config";
import { LANGUAGES } from "./languages";
import { LIMITS } from "./limits";
import { sampleForm } from "../test/sampleForm";

function preset(sections: Partial<Preset> = {}): Preset {
  return {
    id: "cfg-1",
    name: "kotlin",
    description: null,
    ownerEmail: "tester@example.invalid",
    createdAt: "2026-08-01T00:00:00Z",
    updatedAt: "2026-08-01T00:00:00Z",
    ...sections,
  };
}

// GET returns camelCase section keys while POST/PUT takes snake_case ones, so a
// saved-then-reloaded preset only round-trips through this rename.
function reload(payload: Record<string, unknown>): Preset {
  return preset({
    name: String(payload.name),
    description: (payload.description as string | null) ?? null,
    main: payload.main as Preset["main"],
    repoSearch: payload.repo_search as Preset["repoSearch"],
    prSearch: payload.pr_search as Preset["prSearch"],
    commitSearch: payload.commit_search as Preset["commitSearch"],
    taskGeneration: payload.task_generation as Preset["taskGeneration"],
    executionValidation: payload.execution_validation as Preset["executionValidation"],
    docker: payload.docker as Preset["docker"],
  });
}

function section(payload: Record<string, unknown>, key: string): Record<string, unknown> {
  return payload[key] as Record<string, unknown>;
}
function filter(payload: Record<string, unknown>, sectionKey: string, field: string): Record<string, unknown> {
  return section(payload, sectionKey)[field] as Record<string, unknown>;
}

describe("buildPayload", () => {
  it("keeps GitHub issue settings URL-free", () => {
    expect(section(buildPayload(sampleForm()), "main").issue_system).toBe("GITHUB");
  });

  it("serializes and reloads the configured YouTrack instance URL", () => {
    const form = sampleForm();
    form.main.issue_system = "YOUTRACK";
    form.main.youtrack_url = "https://youtrack.example.invalid";

    const payload = buildPayload(form);

    expect(section(payload, "main").issue_system).toEqual({ provider: "YOUTRACK", url: "https://youtrack.example.invalid" });
    expect(buildForm(reload(payload)).main.youtrack_url).toBe("https://youtrack.example.invalid");
  });

  it("serializes Jira's configured public instance URL", () => {
    const form = sampleForm();
    form.main.issue_system = "JIRA";
    form.main.jira_url = "https://jira.example.invalid";

    expect(section(buildPayload(form), "main").issue_system).toEqual({ provider: "JIRA", url: "https://jira.example.invalid" });
  });

  it("sends the AI diff filter's question and model identifier as strings and reads them back", () => {
    const form = sampleForm();
    form.pr_search.ai_diff_filter = { enabled: true, prompt: "Does it fix a bug?", model: "example-provider-model" };
    const payload = buildPayload(form);
    expect(filter(payload, "pr_search", "ai_diff_filter")).toEqual({ enabled: true, prompt: "Does it fix a bug?", model: "example-provider-model" });
    expect(buildForm(reload(payload)).pr_search.ai_diff_filter).toEqual({ enabled: true, prompt: "Does it fix a bug?", model: "example-provider-model" });
  });

  it("sends no sealed-class discriminator on the search sections", () => {
    const payload = buildPayload(sampleForm());
    for (const key of ["repo_search", "pr_search", "commit_search"]) {
      expect(section(payload, key)).not.toHaveProperty("type");
    }
  });

  it("names the repo dependency list has_all_dependencies, the key the backend reads", () => {
    const form = sampleForm();
    form.repo_search.has_dependency_filter = {
      enabled: true,
      has_all_dependencies: ["com.google.guava:guava"],
      has_at_least_one_dependencies: [],
    };
    const emitted = filter(buildPayload(form), "repo_search", "has_dependency_filter");
    expect(emitted.has_all_dependencies).toEqual(["com.google.guava:guava"]);
    expect(emitted).not.toHaveProperty("dependencies");
  });

  // Keys the backend silently drops are worse than useless: they read as settings
  // that took effect. None of them are emitted at all.
  it("never sends the keys the backend ignores", () => {
    const payload = buildPayload(sampleForm());
    const flat = JSON.stringify(payload);
    for (const ignored of ["quality_gate", "run_level", "run-level"]) {
      expect(flat).not.toContain(ignored);
    }
  });

  it("sends only the params its filter declares, dropping anything else in the form state", () => {
    const form = sampleForm();
    form.repo_search.topic_filter = { enabled: true, topic: "security", stray_key: "dropped" };
    const emitted = filter(buildPayload(form), "repo_search", "topic_filter");
    expect(emitted).toEqual({ enabled: true, topic: "security" });
  });

  it("floors a stored cutoff of 0, which would otherwise search from now and match nothing", () => {
    const form = sampleForm();
    form.main.code_change_cutoff_months = 0;
    expect(section(buildPayload(form), "main").code_change_cutoff_months).toBe(
      LIMITS.codeChangeCutoffMonths.min,
    );
  });

  it("leaves a real cutoff untouched", () => {
    const form = sampleForm();
    form.main.code_change_cutoff_months = 24;
    expect(section(buildPayload(form), "main").code_change_cutoff_months).toBe(24);
  });

  it("sends an empty optional number as null rather than 0, which would mean a zero bound", () => {
    const form = sampleForm();
    form.repo_search.star_count_filter = { enabled: true, min_stars: 100, max_stars: null };
    const stars = filter(buildPayload(form), "repo_search", "star_count_filter");
    expect(stars.max_stars).toBeNull();
    expect(stars.min_stars).toBe(100);
  });

  it("sends an empty required number as 0", () => {
    const form = sampleForm();
    form.repo_search.test_file_count_filter = { enabled: true, min_test_files: null };
    expect(filter(buildPayload(form), "repo_search", "test_file_count_filter").min_test_files).toBe(0);
  });

  // The parent filter used to be a nullable string, where "" and null both meant "unconstrained".
  // It is a list now, so an unconstrained parent is just an empty one.
  it("sends the parent dependency as a list, with no `dependency` key left behind", () => {
    const form = sampleForm();
    form.repo_search.has_parent_dependency_filter = {
      enabled: true,
      has_at_least_one_parent_dependencies: ["org.springframework.boot:spring-boot-starter-parent"],
    };
    const parent = filter(buildPayload(form), "repo_search", "has_parent_dependency_filter");
    expect(parent.has_at_least_one_parent_dependencies).toEqual([
      "org.springframework.boot:spring-boot-starter-parent",
    ]);
    expect(parent).not.toHaveProperty("dependency");
  });

  it("sends an unconstrained parent as an empty list", () => {
    const parent = filter(buildPayload(sampleForm()), "repo_search", "has_parent_dependency_filter");
    expect(parent.has_at_least_one_parent_dependencies).toEqual([]);
  });

  it("emits a disabled filter with its params rather than omitting the field", () => {
    const form = sampleForm();
    delete form.commit_search.complexity_filter;
    const emitted = filter(buildPayload(form), "commit_search", "complexity_filter");
    // An absent value falls back to the param's floor, disabled or not.
    expect(emitted).toEqual({ enabled: false, max_files: 1 });
  });

  it("trims the name and turns a blank description into null", () => {
    const form = sampleForm();
    form.name = "  kotlin  ";
    form.description = "   ";
    const payload = buildPayload(form);
    expect(payload.name).toBe("kotlin");
    expect(payload.description).toBeNull();
  });

  it("nulls the blank docker strings so the backend applies its own defaults", () => {
    const form = sampleForm();
    form.docker.agent_explanation = "  ";
    form.docker.build_platform = "";
    form.docker.post_clone_script = "\n";
    const docker = section(buildPayload(form), "docker");
    const image = docker.image as Record<string, unknown>;
    expect(image.agent_explanation).toBeNull();
    expect(image.build_platform).toBeNull();
    expect(docker.post_clone_script).toBeNull();
  });

  it("nests image saving under execution_validation the way the backend expects", () => {
    const form = sampleForm();
    form.validation.image_tag = "v1";
    expect(section(buildPayload(form), "execution_validation")).toMatchObject({
      clone_method: "SSH",
      validation_strategy: "SWE_BENCH",
      max_docker_repair_attempts: 3,
      image_saving: {
        method: "PUSH",
        image_tag: "v1",
        registry: {
          credentials: "GAR",
          registry: "example.invalid",
          repository: "example.invalid/your-project/validation-images",
        },
      },
    });
  });
});

describe("buildForm", () => {
  it("maps local-only image saving methods onto the push toggle", () => {
    const load = (method: string) =>
      buildForm(preset({ executionValidation: { image_saving: { method } } })).validation.push_images;
    expect(load("COMMIT_AND_PUSH")).toBe(true);
    expect(load("COMMIT")).toBe(false);
    expect(load("NONE")).toBe(false);
  });

  it("splits a loaded repository into its registry and the path after it", () => {
    const registry = { registry: "example.invalid", repository: "example.invalid/your-project/validation-images" };
    const loaded = buildForm(preset({ executionValidation: { image_saving: { method: "PUSH", registry } } })).validation;
    expect(loaded).toMatchObject({ image_registry: "example.invalid", image_path: "your-project/validation-images" });
  });

  it("keeps pushing where a repository saved under another registry's host pushed", () => {
    const registry = { registry: "registry.example.invalid", repository: "other.example/team/images" };
    const form = buildForm(preset({ executionValidation: { image_saving: { method: "PUSH", registry } } }));
    expect(section(buildPayload(form), "execution_validation")).toMatchObject({
      image_saving: { registry: { registry: "other.example", repository: "other.example/team/images" } },
    });
  });

  it("round-trips a saved preset back to the same payload", () => {
    const form = sampleForm();
    form.name = "kotlin";
    form.description = "Kotlin repositories";
    form.main.code_change_type = "COMMIT";
    form.fetch_version = true;
    form.validation.push_images = false;
    form.docker.post_clone_script = "echo hi";
    form.repo_search.file_content_matches_filter = {
      enabled: true,
      file_path_suffixes: ["build.gradle.kts"],
      required_groups: [["junit", "kotest"], ["mavenCentral\\(\\)"]],
      max_files_to_read: 20,
      max_depth: 2,
    };

    const first = buildPayload(form);
    expect(buildPayload(buildForm(reload(first)))).toEqual(first);
  });

  // The dependency hints and the empty-lists tip are presentation only; nothing about them may
  // reach the backend, which now rejects filter keys the config model does not declare.
  it("keeps the dependency suggestions out of the payload", () => {
    const dep = filter(buildPayload(sampleForm()), "repo_search", "has_dependency_filter");
    expect(Object.keys(dep).sort()).toEqual([
      "enabled",
      "has_all_dependencies",
      "has_at_least_one_dependencies",
    ]);
    expect(dep.has_all_dependencies).toEqual([]);
    expect(dep.has_at_least_one_dependencies).toEqual([]);
  });

  it("reloads both dependency lists, the pair a stored `dependencies` key used to collapse into", () => {
    const form = sampleForm();
    form.repo_search.has_dependency_filter = {
      enabled: true,
      has_all_dependencies: ["org.springframework.boot:spring-boot"],
      has_at_least_one_dependencies: ["junit:junit", "org.junit.jupiter:junit-jupiter"],
    };

    const loaded = buildForm(reload(buildPayload(form))).repo_search.has_dependency_filter;
    expect(loaded.has_all_dependencies).toEqual(["org.springframework.boot:spring-boot"]);
    expect(loaded.has_at_least_one_dependencies).toEqual([
      "junit:junit",
      "org.junit.jupiter:junit-jupiter",
    ]);
  });

  // A pre-V16 row stores the list under `dependencies`; the backend drops it on read, so the
  // section arrives with the key absent. It has to read as empty, never as undefined — the
  // editor would then save `undefined` over whatever the migration is about to put there.
  it("reads an absent dependency list as empty rather than undefined", () => {
    const loaded = buildForm(
      preset({
        repoSearch: {
          has_dependency_filter: { enabled: true, dependencies: ["org.springframework.boot:spring-boot"] },
        },
      }),
    ).repo_search.has_dependency_filter;

    expect(loaded.enabled).toBe(true);
    expect(loaded.has_all_dependencies).toEqual([]);
    expect(loaded.has_at_least_one_dependencies).toEqual([]);
    expect(loaded).not.toHaveProperty("dependencies");
  });

  it("reads what a preset lacks as empty, or as the first of its options, not as another preset's settings", () => {
    const form = buildForm(preset({ main: { code_change_type: "COMMIT" } }));
    expect(form.main.code_change_type).toBe("COMMIT");
    expect(form.main.vcs).toBe("GITHUB");
    expect(form.main.issue_system).toBe("GITHUB");
    expect(form.main.youtrack_url).toBe("");
    expect(form.main.code_change_cutoff_months).toBe(0);
    expect(form.validation.push_images).toBe(false);
    expect(form.validation.image_registry).toBe("");
    expect(form.docker.dockerfile_directory).toBe("");
  });

  it("keeps a filter the response omits renderable: off, with empty params", () => {
    const form = buildForm(preset({ repoSearch: { type: "search" } }));
    expect(form.repo_search.language_filter).toEqual({ enabled: false, language: "" });
    expect(form.repo_search.star_count_filter).toEqual({ enabled: false, min_stars: 0, max_stars: null });
  });

  it("preserves an explicit null on a nullable field instead of substituting a number", () => {
    const form = buildForm(
      preset({
        repoSearch: { star_count_filter: { enabled: true, min_stars: 5, max_stars: null } },
      }),
    );
    expect(form.repo_search.star_count_filter.max_stars).toBeNull();
  });

  it("coerces a wrongly typed value rather than propagating it into the form", () => {
    const form = buildForm(
      preset({
        main: { code_change_cutoff_months: "not a number" },
        repoSearch: {
          contains_file_filter: { enabled: true, contains_all_files: "pom.xml" },
          test_file_count_filter: { enabled: true, min_test_files: "12" },
        },
      }),
    );
    expect(form.main.code_change_cutoff_months).toBe(0);
    // A bare string is not a list: it degrades to empty rather than to characters.
    expect(form.repo_search.contains_file_filter.contains_all_files).toEqual([]);
    expect(form.repo_search.test_file_count_filter.min_test_files).toBe(12);
  });

  it("loads the mounts a preset carries, and none when it carries none", () => {
    const loaded = buildForm(
      preset({ docker: { mounts: [{ machine_path: "a", container_path: "b", create_if_not_exists: false }] } }),
    );
    expect(loaded.docker.mounts).toEqual([
      { machine_path: "a", container_path: "b", create_if_not_exists: false },
    ]);
    expect(buildForm(preset({ docker: { mounts: [] } })).docker.mounts).toEqual([]);
  });
});

describe("excluded_directories_filter", () => {
  const excluded = { enabled: true, directories: ["community/"] };

  it("keeps a loaded commit and PR filter when the preset is saved again", () => {
    const saved = buildPayload(buildForm(preset({ commitSearch: { excluded_directories_filter: excluded }, prSearch: { excluded_directories_filter: excluded } })));
    expect(filter(saved, "commit_search", "excluded_directories_filter")).toEqual(excluded);
    expect(filter(saved, "pr_search", "excluded_directories_filter")).toEqual(excluded);
  });

  it("is off with no directories in a new preset, the backend's default", () => {
    expect(filter(buildPayload(sampleForm()), "commit_search", "excluded_directories_filter")).toEqual({ enabled: false, directories: [] });
  });

  // The backend's inertFilters does not reject it either: an empty list only excludes nothing.
  it("does not block a save when it is on with no directories", () => {
    const form = sampleForm();
    form.main.code_change_type = "COMMIT";
    form.commit_search.excluded_directories_filter = { enabled: true, directories: [] };
    expect(filterConfigError(form)).toBeNull();
  });
});

describe("settings the editor does not change", () => {
  const docker = {
    image: { dockerfile_directory: "docker/jvm/", docker_image_tag: "benchmark-agent-env" },
    mounts: [
      { machine_path: "example-validation-cache", container_path: "/home/agent/.cache", create_if_not_exists: false, type: "volume" },
    ],
    repository_in_image: true,
    env_passthrough: ["EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"],
    skip_container_validation: true,
    bazel_testlogs: "out/bazel-testlogs",
    git_credentials: [{ host: "git.example.invalid", username_env: "EXAMPLE_CLIENT_ID", password_env: "EXAMPLE_CLIENT_SECRET" }],
  };
  const cacheHousekeeping = {
    enabled: true,
    reserve_gb: 5,
    helper_image: "ubuntu:24.04",
    targets: [
      { name: "build-cache", volume: "example-validation-cache", subdir: "build-cache", max_gb: 5, cleanup: "docker/cleanup/docker-build-cache.sh" },
    ],
  };
  const executionValidation = {
    clone_method: "SSH",
    cache_housekeeping: cacheHousekeeping,
    agent_profile: "STANDARD",
    execution_timeout_minutes: 200,
  };

  it("keeps the docker fields when a loaded preset is saved again", () => {
    const saved = section(buildPayload(buildForm(preset({ docker }))), "docker");
    expect(saved.repository_in_image).toBe(true);
    expect(saved.env_passthrough).toEqual(["EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"]);
    expect(saved.skip_container_validation).toBe(true);
    expect(saved.bazel_testlogs).toBe("out/bazel-testlogs");
    expect(saved.git_credentials).toEqual(docker.git_credentials);
    expect((saved.mounts as Record<string, unknown>[]).map((m) => m.type)).toEqual(["volume"]);
  });

  it("keeps cache housekeeping exactly as loaded, in a saved preset and in a validation run", () => {
    const form = buildForm(preset({ executionValidation }));
    expect(section(buildPayload(form), "execution_validation").cache_housekeeping).toEqual(cacheHousekeeping);
    expect(section(validationRunConfig(form), "execution_validation").cache_housekeeping).toEqual(cacheHousekeeping);
  });

  it("keeps the standard agent profile in a saved preset and validation run", () => {
    const form = buildForm(preset({ executionValidation }));
    expect(section(buildPayload(form), "execution_validation").agent_profile).toBe("STANDARD");
    expect(section(validationRunConfig(form), "execution_validation").agent_profile).toBe("STANDARD");
  });

  it("keeps the execution timeout, in a saved preset and in a validation run", () => {
    const form = buildForm(preset({ executionValidation }));
    expect(section(buildPayload(form), "execution_validation").execution_timeout_minutes).toBe(200);
    expect(section(validationRunConfig(form), "execution_validation").execution_timeout_minutes).toBe(200);
  });

  it("round-trips a preset that sets all of them back to the same payload", () => {
    const first = buildPayload(buildForm(preset({ docker, executionValidation })));
    expect(buildPayload(buildForm(reload(first)))).toEqual(first);
  });

  it("sends them unset, and no cache housekeeping or execution timeout, for a preset that sets none of them", () => {
    const saved = buildPayload(sampleForm());
    expect(section(saved, "docker").repository_in_image).toBe(false);
    expect(section(saved, "docker").env_passthrough).toEqual([]);
    expect(section(saved, "docker").skip_container_validation).toBe(false);
    expect(section(saved, "docker").bazel_testlogs).toBeNull();
    expect(section(saved, "docker").git_credentials).toEqual([]);
    expect(section(saved, "execution_validation")).not.toHaveProperty("cache_housekeeping");
    expect(section(saved, "execution_validation")).not.toHaveProperty("execution_timeout_minutes");
    expect(section(saved, "execution_validation").agent_profile).toBe("STANDARD");
  });

  it("lists only the docker settings a preset turns on", () => {
    expect(fileOnlyDockerRows(buildForm(preset({ docker })))).toEqual([
      { k: "Repository", v: "In the image: checked out, not cloned" },
      { k: "Dockerfile validation", v: "Skipped: the Dockerfile is stored unvalidated" },
      { k: "Bazel test logs", v: "out/bazel-testlogs · results per test method" },
      { k: "Passed-through env", v: "EXAMPLE_CLIENT_ID, EXAMPLE_CLIENT_SECRET" },
      { k: "Git credentials", v: "git.example.invalid from EXAMPLE_CLIENT_ID / EXAMPLE_CLIENT_SECRET" },
      { k: "Volume mounts", v: "example-validation-cache" },
    ]);
    expect(fileOnlyDockerRows(sampleForm())).toEqual([]);
  });

  it("shows them on the run page next to the settings the editor does change", () => {
    const groups = describeConfig(preset({ docker, executionValidation }), "VALIDATION");
    const keys = (title: string) => groups.find((g) => g.title === title)?.rows.map((r) => r.k) ?? [];
    expect(keys("Validation")).toContain("Validation worker profile");
    expect(keys("Validation")).not.toContain("Cache housekeeping");
    expect(keys("Docker environment")).toEqual(expect.arrayContaining(["Repository", "Bazel test logs", "Volume mounts"]));
  });
});

describe("run configs", () => {
  it("sends search sections only for a search run", () => {
    const config = searchRunConfig(sampleForm());
    expect(Object.keys(config).sort()).toEqual([
      "commit_search",
      "main",
      "pr_search",
      "repo_search",
      "task_generation",
    ]);
  });

  it("sends validation and docker only for a validation run", () => {
    const config = validationRunConfig(sampleForm());
    expect(Object.keys(config).sort()).toEqual(["docker", "execution_validation", "main"]);
  });

  it("agrees with the saved payload on the sections both carry", () => {
    const form = sampleForm();
    const payload = buildPayload(form);
    expect(searchRunConfig(form).repo_search).toEqual(payload.repo_search);
    expect(validationRunConfig(form).execution_validation).toEqual(payload.execution_validation);
  });
});

describe("VCS support", () => {
  it("exposes GitHub as the retained provider and its filters", () => {
    expect(VCS_IDS).toEqual(["GITHUB"]);
    const form = sampleForm();
    for (const field of ["star_count_filter", "topic_filter", "is_internal_filter", "has_recent_issue_resolving_merged_pr_filter"])
      form.repo_search[field].enabled = true;
    const repo = section(buildPayload(form), "repo_search");
    for (const field of ["star_count_filter", "topic_filter", "is_internal_filter", "has_recent_issue_resolving_merged_pr_filter"])
      expect(repo[field]).toMatchObject({ enabled: true });
  });

  it("keeps all search filters available for GitHub", () => {
    expect(filtersFor(REPO_FILTERS, "GITHUB")).toEqual(REPO_FILTERS);
    expect(filtersFor(PR_FILTERS, "GITHUB")).toEqual(PR_FILTERS);
    expect(filtersFor(COMMIT_FILTERS, "GITHUB")).toEqual(COMMIT_FILTERS);
  });
});

describe("language suggestions", () => {
  const typeLanguage = (form: ConfigForm, language: string) => withFilterPatch(form, "repo_search", "language_filter", { language });
  const commit = (form: ConfigForm) => withFilterCommit(form, "repo_search", "language_filter");
  const setLanguage = (form: ConfigForm, language: string) => commit(typeLanguage(form, language));
  const typing = (form: ConfigForm, text: string): ConfigForm => {
    let f = typeLanguage(form, "");
    for (let i = 1; i <= text.length; i++) f = typeLanguage(f, text.slice(0, i));
    return f;
  };
  const codeExtensions = (form: ConfigForm) => form.pr_search.has_code_file_filter.file_extensions;

  it("moves every untouched language-dependent list to the committed language", () => {
    const form = setLanguage(sampleForm(), "Java");
    for (const section of ["pr_search", "commit_search"] as const) {
      expect(form[section].has_code_file_filter.file_extensions).toEqual([".java"]);
      expect(form[section].has_test_file_filter.file_extensions).toEqual([".java"]);
    }
    expect(form.repo_search.contains_file_filter).toMatchObject({
      contains_all_files: [],
      contains_at_least_one_files: ["pom.xml", "build.gradle", "build.gradle.kts"],
    });
    expect(form.repo_search.file_content_matches_filter.file_path_suffixes).toEqual(["pom.xml", "build.gradle", "build.gradle.kts"]);
  });

  it("moves nothing until the language is committed", () => {
    expect(codeExtensions(typeLanguage(sampleForm(), "Java"))).toEqual([".kt", ".kts"]);
  });

  it("never applies the shorter language a name is typed through", () => {
    const form = commit(typing(sampleForm(), "Clojure"));
    expect(codeExtensions(form)).toEqual([".clj", ".cljs", ".cljc"]);
    expect(form.repo_search.contains_file_filter.contains_at_least_one_files).toEqual(["project.clj", "deps.edn"]);
  });

  it("keeps a list the user edited, while the untouched ones still move", () => {
    let form = withFilterPatch(sampleForm(), "pr_search", "has_test_file_filter", { file_extensions: [".kt", "Test.kts"] });
    form = setLanguage(form, "Python");
    expect(form.pr_search.has_test_file_filter.file_extensions).toEqual([".kt", "Test.kts"]);
    expect(codeExtensions(form)).toEqual([".py"]);
  });

  it("refills an emptied list: on, it would match nothing", () => {
    const form = withFilterPatch(sampleForm(), "pr_search", "has_code_file_filter", { file_extensions: [] });
    expect(codeExtensions(setLanguage(form, "Go"))).toEqual([".go"]);
  });

  it("refills Contains files once both its lists are emptied", () => {
    const form = withFilterPatch(sampleForm(), "repo_search", "contains_file_filter", { contains_all_files: [], contains_at_least_one_files: [] });
    expect(setLanguage(form, "Rust").repo_search.contains_file_filter.contains_all_files).toEqual(["Cargo.toml"]);
  });

  it("treats a reordered suggestion as untouched", () => {
    const form = withFilterPatch(sampleForm(), "pr_search", "has_code_file_filter", { file_extensions: [".kts", ".kt"] });
    expect(codeExtensions(setLanguage(form, "Rust"))).toEqual([".rs"]);
  });

  // Matching any language's suggestion would take a deliberate choice for an untouched one.
  it("keeps values that only match another language's suggestion than the previous one", () => {
    const javaFiles = { contains_all_files: [], contains_at_least_one_files: ["pom.xml", "build.gradle", "build.gradle.kts"] };
    const form = withFilterPatch(sampleForm(), "repo_search", "contains_file_filter", javaFiles);
    expect(setLanguage(form, "Python").repo_search.contains_file_filter).toMatchObject(javaFiles);
  });

  it("matches the language case-insensitively", () => {
    expect(codeExtensions(setLanguage(sampleForm(), "  python "))).toEqual([".py"]);
  });

  it("leaves everything alone for a language outside the table, and moves on from it to the next known one", () => {
    const before = sampleForm();
    const unknown = setLanguage(before, "Zig");
    expect(unknown.pr_search).toEqual(before.pr_search);
    expect(unknown.repo_search.contains_file_filter).toEqual(before.repo_search.contains_file_filter);
    expect(codeExtensions(setLanguage(unknown, "Java"))).toEqual([".java"]);
  });

  it("keeps a filter the language suggests nothing for, and moves it with the next language", () => {
    const shell = setLanguage(sampleForm(), "Shell");
    expect(codeExtensions(shell)).toEqual([".sh", ".bash", ".zsh"]);
    expect(shell.repo_search.contains_file_filter.contains_all_files).toEqual(["build.gradle.kts"]);
    expect(setLanguage(shell, "Go").repo_search.contains_file_filter.contains_all_files).toEqual(["go.mod"]);
  });

  it("only reacts to the language itself, not to toggling its filter", () => {
    const form = withFilterPatch(setLanguage(sampleForm(), "Go"), "repo_search", "language_filter", { enabled: false });
    expect(codeExtensions(commit(form))).toEqual([".go"]);
  });

  it("never shares a list with the language table", () => {
    const form = setLanguage(sampleForm(), "Go");
    (codeExtensions(form) as string[]).push(".mod");
    expect(codeExtensions(setLanguage(sampleForm(), "Go"))).toEqual([".go"]);
  });

  it("offers suggestions only for a committed, known language while its filter is on", () => {
    const form = sampleForm();
    expect(formLanguage(form)?.name).toBe("Kotlin");
    expect(formLanguage(typeLanguage(form, "Java"))).toBeUndefined();
    expect(formLanguage(setLanguage(form, "Java"))?.name).toBe("Java");
    expect(formLanguage(setLanguage(form, "Zig"))).toBeUndefined();
    expect(formLanguage(withFilterPatch(form, "repo_search", "language_filter", { enabled: false }))).toBeUndefined();
  });

  it("treats a loaded preset's language as committed", () => {
    const loaded = buildForm(preset({ repoSearch: { language_filter: { enabled: true, language: "Go" } } }));
    expect(formLanguage(loaded)?.name).toBe("Go");
  });

  it("offers every suggested value in the filters' dropdowns", () => {
    const options = (field: string, key: string) =>
      [...REPO_FILTERS, ...PR_FILTERS].find((d) => d.field === field)!.params!.find((p) => p.key === key)!.options;
    for (const l of LANGUAGES) {
      expect(options("language_filter", "language")).toContain(l.name);
      expect(options("has_code_file_filter", "file_extensions")).toEqual(expect.arrayContaining(l.extensions));
      expect(options("contains_file_filter", "contains_all_files")).toEqual(expect.arrayContaining(l.buildFiles?.all ?? []));
      expect(options("contains_file_filter", "contains_at_least_one_files")).toEqual(expect.arrayContaining(l.buildFiles?.atLeastOne ?? []));
      expect(options("file_content_matches_filter", "file_path_suffixes")).toEqual(expect.arrayContaining(l.manifests ?? []));
    }
  });
});

describe("languageReview", () => {
  const setLanguage = (form: ConfigForm, language: string) =>
    withFilterCommit(withFilterPatch(form, "repo_search", "language_filter", { language }), "repo_search", "language_filter");
  const kotlinTestFiles = (form: ConfigForm) =>
    withFilterPatch(form, "pr_search", "has_test_file_filter", { file_extensions: [".kt", "Test.kts"] });

  it("has nothing to say while every filter holds the language's suggestions", () => {
    expect(languageReview(sampleForm())).toBeNull();
    expect(languageReview(setLanguage(sampleForm(), "Java"))).toBeNull();
  });

  it("names the enabled filters that differ from the language's suggestions", () => {
    expect(languageReview(setLanguage(kotlinTestFiles(sampleForm()), "Java"))?.differing).toEqual(["Has test file"]);
  });

  it("says nothing while the language is still being typed", () => {
    const form = withFilterPatch(kotlinTestFiles(sampleForm()), "repo_search", "language_filter", { language: "Jav" });
    expect(languageReview(form)).toBeNull();
  });

  it("names the filters still on the previous language's values when the new one has no suggestions", () => {
    const review = languageReview(setLanguage(sampleForm(), "Zig"));
    expect(review?.language).toBe("Zig");
    expect(review?.unsuggested).toEqual([{ from: "Kotlin", filters: ["Contains files", "Has code file", "Has test file"] }]);
  });

  it("names a filter the language suggests nothing for", () => {
    expect(languageReview(setLanguage(sampleForm(), "SQL"))?.unsuggested).toEqual([{ from: "Kotlin", filters: ["Contains files"] }]);
  });

  it("flags the patterns no language suggests once the language differs from the one the form was loaded with", () => {
    const form = withFilterPatch(sampleForm(), "repo_search", "has_dependency_filter", {
      enabled: true,
      has_all_dependencies: ["io.ktor:ktor-server-core"],
    });
    const java = setLanguage(form, "Java");
    expect(languageReview(java)?.patterns).toEqual({ from: "Kotlin", filters: ["Has dependency"] });
    expect(languageReview(setLanguage(java, "kotlin"))).toBeNull();
  });

  it("moves every differing enabled filter onto the suggestions, leaving the disabled ones", () => {
    let form = kotlinTestFiles(sampleForm());
    form = withFilterPatch(form, "repo_search", "file_content_matches_filter", { file_path_suffixes: ["libs.versions.toml"] });
    form = withLanguageSuggestions(setLanguage(form, "Java"));
    expect(form.pr_search.has_test_file_filter.file_extensions).toEqual([".java"]);
    expect(form.repo_search.file_content_matches_filter.file_path_suffixes).toEqual(["libs.versions.toml"]);
    expect(languageReview(form)).toBeNull();
  });
});

describe("enabledCount", () => {
  it("counts only the filters that are on", () => {
    const form = sampleForm();
    const expected = REPO_FILTERS.filter((d) => form.repo_search[d.field]?.enabled).length;
    expect(enabledCount(REPO_FILTERS, form.repo_search)).toBe(expected);
  });

  it("ignores filters the map has no entry for", () => {
    expect(enabledCount(REPO_FILTERS, {})).toBe(0);
  });

  // Commit-only filters live in the commit map, so counting them against the PR
  // definitions would silently under-report.
  it("counts against the definitions it is given", () => {
    const form = sampleForm();
    expect(enabledCount(COMMIT_FILTERS, form.commit_search)).toBeGreaterThan(0);
  });
});

describe("presetSummary", () => {
  it("names the change type", () => {
    expect(presetSummary(preset({ main: { code_change_type: "COMMIT" } }))).toBe("Commits");
    expect(presetSummary(preset({ main: { code_change_type: "PR" } }))).toBe("PRs");
  });

  it("falls back to PRs for a preset with no main section", () => {
    expect(presetSummary(preset())).toBe("PRs");
  });
});

describe("describeConfig", () => {
  function titles(kind: "SEARCH" | "VALIDATION" | "UNKNOWN", p: Preset = preset()): string[] {
    return describeConfig(p, kind).map((g) => g.title);
  }
  function rows(kind: "SEARCH" | "VALIDATION" | "UNKNOWN", title: string, p: Preset = preset()) {
    return describeConfig(p, kind).find((g) => g.title === title)?.rows ?? [];
  }

  it("shows the search half for a search run and the validation half for a validation run", () => {
    expect(titles("SEARCH")).toEqual(["Main", "Repository filters", "Pull request filters"]);
    expect(titles("VALIDATION")).toEqual(["Validation", "Docker environment"]);
  });

  it("shows both halves when the run kind is unknown", () => {
    expect(titles("UNKNOWN")).toEqual([
      "Main",
      "Repository filters",
      "Pull request filters",
      "Validation",
      "Docker environment",
    ]);
  });

  it("describes commit filters when the preset searches commits", () => {
    const commits = preset({ main: { code_change_type: "COMMIT" } });
    expect(titles("SEARCH", commits)).toContain("Commit filters");
    expect(rows("SEARCH", "Commit filters", commits).map((r) => r.k)).toContain("Single parent");
  });

  it("mutes an off filter rather than dropping the row", () => {
    const off = preset({ repoSearch: { topic_filter: { enabled: false, topic: "web" } } });
    expect(rows("SEARCH", "Repository filters", off)).toContainEqual({
      k: "GitHub topic",
      v: "Off",
      muted: true,
    });
  });

  it("labels the params of a multi-param filter, which are ambiguous as bare values", () => {
    const stars = preset({ repoSearch: { star_count_filter: { enabled: true, min_stars: 100, max_stars: 5000 } } });
    expect(rows("SEARCH", "Repository filters", stars)).toContainEqual({
      k: "Star count",
      v: "On · min stars 100 · max stars 5000",
    });
  });

  it("leaves a single-param filter's value unlabelled", () => {
    const topic = preset({ repoSearch: { topic_filter: { enabled: true, topic: "database" } } });
    expect(rows("SEARCH", "Repository filters", topic)).toContainEqual({
      k: "GitHub topic",
      v: "On · database",
    });
  });

  it("renders required groups as alternatives within a group", () => {
    const groups = preset({
      repoSearch: {
        file_content_matches_filter: {
          enabled: true,
          file_path_suffixes: ["build.gradle"],
          required_groups: [["junit", "kotest"], ["mavenCentral"]],
          max_files_to_read: 20,
          max_depth: 2,
        },
      },
    });
    const row = rows("SEARCH", "Repository filters", groups).find((r) => r.k === "File content matches");
    expect(row?.v).toContain("(junit | kotest) + (mavenCentral)");
  });

  it("says a 0-month cutoff matched nothing instead of showing it as a range", () => {
    const zero = preset({ main: { code_change_cutoff_months: 0 } });
    expect(rows("SEARCH", "Main", zero)).toContainEqual({
      k: "Tasks from last",
      v: "0 months — matched nothing",
    });
  });

  it("shows the cutoff as a window of months", () => {
    expect(rows("SEARCH", "Main", preset({ main: { code_change_cutoff_months: 24 } }))).toContainEqual({
      k: "Tasks from last",
      v: "24 months",
    });
  });

  it("dashes an empty value rather than leaving the cell blank", () => {
    const blank = preset({ docker: { post_clone_script: null } });
    expect(rows("VALIDATION", "Docker environment", blank)).toContainEqual({
      k: "Post-clone script",
      v: "—",
      muted: true,
    });
  });

  it("mutes image saving when nothing is pushed and spells out the target when it is", () => {
    const saving = (method: string) =>
      preset({ executionValidation: { image_saving: { method, image_tag: "v2", registry: { registry: "reg.example" } } } });
    expect(rows("VALIDATION", "Validation", saving("NONE"))).toContainEqual({ k: "Image saving", v: "None", muted: true });
    expect(rows("VALIDATION", "Validation", saving("PUSH"))).toContainEqual({
      k: "Image saving",
      v: "PUSH · reg.example · v2",
      muted: false,
    });
  });

  it("reports every group's rows for a preset with no sections at all", () => {
    for (const group of describeConfig(preset(), "UNKNOWN")) {
      expect(group.rows.length).toBeGreaterThan(0);
    }
  });
});

// An empty suffix list reads no file, and the filter then rejects every repository.
describe("file_content_matches_filter", () => {
  it.each([
    ["file_path_suffixes", []],
    ["required_groups", []],
  ])("reports %s when it is empty", (key, empty) => {
    const def = REPO_FILTERS.find((d) => d.field === "file_content_matches_filter")!;
    const param = def.params!.find((p) => p.key === key)!;
    expect(paramProblem(param, empty)).toBeTruthy();
  });
});

// Each of these accepts every repository once its lists are empty.
describe("pass-through filters warn when empty", () => {
  it.each([
    ["repo_search", "contains_file_filter"],
    ["repo_search", "has_dependency_filter"],
    ["repo_search", "has_parent_dependency_filter"],
  ])("%s.%s declares warnWhenAllEmpty", (section, field) => {
    const defs = { repo_search: REPO_FILTERS, pr_search: PR_FILTERS, commit_search: COMMIT_FILTERS }[section]!;
    expect(defs.find((d) => d.field === field)?.warnWhenAllEmpty).toBeTruthy();
  });
});

// 0 is not a lenient bound for these — the filter rejects or accepts everything instead.
describe("degenerate numeric bounds", () => {
  it.each([
    ["repo_search", "file_content_matches_filter", "max_files_to_read"],
    ["pr_search", "complexity_filter", "max_files"],
    ["commit_search", "complexity_filter", "max_files"],
    ["repo_search", "test_file_count_filter", "min_test_files"],
  ])("%s.%s.%s declares a floor, and a stored value below it is rejected", (section, field, key) => {
    const defs = { repo_search: REPO_FILTERS, pr_search: PR_FILTERS, commit_search: COMMIT_FILTERS }[section]!;
    const param = defs.find((d) => d.field === field)!.params!.find((p) => p.key === key)!;
    expect(param.min).toBeGreaterThan(0);

    const form = sampleForm();
    form.main.code_change_type = section === "commit_search" ? "COMMIT" : "PR";
    (form as any)[section][field] = { enabled: true, [key]: 0 };
    // Surfaced, not rewritten: flooring it would change what the preset searches for.
    expect(filterConfigError(form)).toContain(param.label);
    expect(filter(buildPayload(form), section, field)[key]).toBe(0);
  });
});

describe("filterConfigError", () => {
  it("passes a form whose enabled filters are filled in", () => {
    expect(filterConfigError(sampleForm())).toBeNull();
  });

  it("requires a YouTrack instance URL for the YouTrack issue system", () => {
    const form = sampleForm();
    form.main.issue_system = "YOUTRACK";
    expect(filterConfigError(form)).toContain("YouTrack instance URL");
    form.main.youtrack_url = "https://youtrack.example.invalid";
    expect(filterConfigError(form)).toBeNull();
  });

  // The model identifier is operator-supplied; a new preset and a loaded one both start blank.
  it("loads an AI diff filter without a model as such, so turning it on asks for one", () => {
    const form = buildForm(preset({ prSearch: { ai_diff_filter: { enabled: false, prompt: "" } } }));
    expect(form.pr_search.ai_diff_filter.model).toBe("");
    form.pr_search.ai_diff_filter = { ...form.pr_search.ai_diff_filter, enabled: true, prompt: "Does it fix a bug?" };
    expect(filterConfigError(form)).toContain("Model");
  });

  it("names the AI diff filter when it is on without a question", () => {
    const form = sampleForm();
    form.pr_search.ai_diff_filter = { enabled: true, prompt: "  ", model: "example-provider-model" };
    expect(filterConfigError(form)).toContain("Question");
  });

  it("names a filter left on with all of its lists empty", () => {
    const form = sampleForm();
    form.repo_search.has_dependency_filter = {
      enabled: true,
      has_all_dependencies: [],
      has_at_least_one_dependencies: [],
    };
    expect(filterConfigError(form)).toContain("Has dependency");
  });

  it("names the individual param when only that one is empty", () => {
    const form = sampleForm();
    form.repo_search.file_content_matches_filter = {
      enabled: true,
      file_path_suffixes: [],
      required_groups: [["spring-boot"]],
      max_files_to_read: 20,
      max_depth: 2,
    };
    expect(filterConfigError(form)).toContain("In files ending with");
  });

  it("ignores an empty filter that is switched off", () => {
    const form = sampleForm();
    form.repo_search.has_dependency_filter = {
      enabled: false,
      has_all_dependencies: [],
      has_at_least_one_dependencies: [],
    };
    expect(filterConfigError(form)).toBeNull();
  });

  // The editor hides the unused section, so a filter left on there must not block a save.
  it("ignores the search section the change type does not use", () => {
    const form = sampleForm();
    form.main.code_change_type = "PR";
    form.commit_search.has_code_file_filter = { enabled: true, file_extensions: [] };
    expect(filterConfigError(form)).toBeNull();

    form.main.code_change_type = "COMMIT";
    expect(filterConfigError(form)).toContain("file");
  });
});

describe("star_count_filter", () => {
  it("rejects a zero floor with no ceiling, which every repository satisfies", () => {
    const form = sampleForm();
    form.repo_search.star_count_filter = { enabled: true, min_stars: 0, max_stars: null };
    expect(filterConfigError(form)).toContain("Star count");
  });

  it.each([
    ["a floor alone", { min_stars: 100, max_stars: null }],
    ["a ceiling alone", { min_stars: 0, max_stars: 5000 }],
  ])("accepts %s", (_label, bounds) => {
    const form = sampleForm();
    form.repo_search.star_count_filter = { enabled: true, ...bounds };
    expect(filterConfigError(form)).toBeNull();
  });
});

// Shared with the save block, so a refused save always has a marked field behind it.
describe("filterNeedsAttention", () => {
  it("flags an enabled filter whose only list is empty", () => {
    const def = REPO_FILTERS.find((d) => d.field === "has_dependency_filter")!;
    expect(filterNeedsAttention(def, { enabled: true, has_all_dependencies: [], has_at_least_one_dependencies: [] })).toBe(true);
  });

  it("flags a numeric bound stored below its floor", () => {
    const def = PR_FILTERS.find((d) => d.field === "complexity_filter")!;
    expect(filterNeedsAttention(def, { enabled: true, max_files: 0 })).toBe(true);
    expect(filterNeedsAttention(def, { enabled: true, max_files: 30 })).toBe(false);
  });

  it("does not flag a filter that is switched off", () => {
    const def = REPO_FILTERS.find((d) => d.field === "has_dependency_filter")!;
    expect(filterNeedsAttention(def, { enabled: false, has_all_dependencies: [] })).toBe(false);
  });

  it("agrees with filterConfigError on every advanced filter", () => {
    const form = sampleForm();
    form.repo_search.contains_file_filter = { enabled: true, contains_all_files: [], contains_at_least_one_files: [] };
    const def = REPO_FILTERS.find((d) => d.field === "contains_file_filter")!;
    expect(def.advanced).toBe(true);
    expect(filterNeedsAttention(def, form.repo_search.contains_file_filter)).toBe(true);
    expect(filterConfigError(form)).toContain(def.label);
  });
});

// required_groups is the only nested param, so it is the only one a shallow test gets wrong.
describe("isEmptyParam matches the backend's blank handling", () => {
  it.each([
    ["no groups", []],
    ["one empty group, as '+ Add group' leaves it", [[]]],
    ["a group of blank patterns", [["", "  "]]],
    ["a blank tag", [""]],
  ])("treats %s as empty", (_label, value) => {
    expect(isEmptyParam(value)).toBe(true);
  });

  it("keeps a group that has a real pattern", () => {
    expect(isEmptyParam([["", "spring-boot"]])).toBe(false);
  });

  // Groups are ANDed, so one empty group breaks the filter even when another is filled in.
  it.each([
    ["no groups", [], "No patterns"],
    ["one empty group", [[]], "No patterns"],
    ["an empty group beside a filled one", [[], ["spring-boot"]], "never match"],
    ["a filled group beside an empty one", [["spring-boot"], []], "never match"],
  ])("reports %s", (_label, groups, expected) => {
    expect(groupsProblem(groups)).toContain(expected);
  });

  it("accepts groups that all have a pattern", () => {
    expect(groupsProblem([["io\\.ktor", "spring-boot"], ["postgresql"]])).toBeNull();
  });

  it("rejects an empty group on submit, as the backend does", () => {
    const form = sampleForm();
    form.repo_search.file_content_matches_filter = {
      enabled: true,
      file_path_suffixes: ["build.gradle.kts"],
      required_groups: [[]],
      max_files_to_read: 20,
      max_depth: 2,
    };
    expect(filterConfigError(form)).toContain("Required groups");
  });
});

describe("file_content_matches_filter with a partly-filled group", () => {
  it("refuses a submit when one group is empty and another is not", () => {
    const form = sampleForm();
    form.repo_search.file_content_matches_filter = {
      enabled: true,
      file_path_suffixes: ["build.gradle.kts"],
      required_groups: [[], ["spring-boot"]],
      max_files_to_read: 20,
      max_depth: 2,
    };
    expect(filterConfigError(form)).toContain("Required groups");
  });
});

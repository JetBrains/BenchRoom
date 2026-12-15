// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { FilterDef, FilterMap } from "../../lib/config";
import { PR_FILTERS, REPO_FILTERS } from "../../lib/config";
import { findLanguage, type Language } from "../../lib/languages";
import { FilterList, LanguageReviewNote } from "./FilterList";

const DEFS: FilterDef[] = [
  {
    field: "has_dependency_filter",
    label: "Has dependency",
    desc: "Declared in the build files",
    warnWhenAllEmpty: "Both lists empty — every repository passes.",
    params: [
      { key: "has_all_dependencies", label: "All of", kind: "tags" },
      { key: "has_at_least_one_dependencies", label: "At least one of", kind: "tags" },
    ],
  },
];

function show(map: FilterMap) {
  render(<FilterList defs={DEFS} map={map} onChange={() => {}} advancedOpen onToggleAdvanced={() => {}} />);
}

const TIP = "Both lists empty — every repository passes.";

afterEach(cleanup);

describe("warnWhenAllEmpty", () => {
  it("warns when the filter is on and every list is empty", () => {
    show({ has_dependency_filter: { enabled: true, has_all_dependencies: [], has_at_least_one_dependencies: [] } });
    expect(screen.getByText(TIP)).toBeTruthy();
  });

  // Filling one list and leaving the other empty is how the filter is normally used, so a
  // per-param warning would fire on a perfectly good config.
  it("stays quiet when only one of the two lists is filled", () => {
    show({
      has_dependency_filter: {
        enabled: true,
        has_all_dependencies: ["org.springframework.boot:spring-boot"],
        has_at_least_one_dependencies: [],
      },
    });
    expect(screen.queryByText(TIP)).toBeNull();
  });

  it("stays quiet while the filter is off, since nothing is being configured", () => {
    show({ has_dependency_filter: { enabled: false, has_all_dependencies: [], has_at_least_one_dependencies: [] } });
    expect(screen.queryByText(TIP)).toBeNull();
  });
});

describe("AI diff filter model input", () => {
  it("keeps arbitrary provider model identifiers editable", () => {
    render(
      <FilterList
        defs={PR_FILTERS.filter((d) => d.field === "ai_diff_filter")}
        map={{ ai_diff_filter: { enabled: true, prompt: "Does it fix a bug?", model: "example-provider-model" } }}
        onChange={() => {}}
        advancedOpen
        onToggleAdvanced={() => {}}
      />,
    );
    expect((screen.getByPlaceholderText("Provider model identifier") as HTMLInputElement).value).toBe("example-provider-model");
  });

  it("shows no model as chosen while none is set, next to the warning asking for one", () => {
    const { container } = render(
      <FilterList
        defs={PR_FILTERS.filter((d) => d.field === "ai_diff_filter")}
        map={{ ai_diff_filter: { enabled: true, prompt: "Does it fix a bug?", model: "" } }}
        onChange={() => {}}
        advancedOpen
        onToggleAdvanced={() => {}}
      />,
    );
    expect((container.querySelector("input") as HTMLInputElement).placeholder).toBe("Provider model identifier");
    expect(screen.getByText("Pick a model.")).toBeTruthy();
  });

  it("drops the placeholder once a model is chosen", () => {
    const { container } = render(
      <FilterList
        defs={PR_FILTERS.filter((d) => d.field === "ai_diff_filter")}
        map={{ ai_diff_filter: { enabled: true, prompt: "Does it fix a bug?", model: "example-provider-model" } }}
        onChange={() => {}}
        advancedOpen
        onToggleAdvanced={() => {}}
      />,
    );
    expect((container.querySelector("input") as HTMLInputElement).value).toBe("example-provider-model");
    expect(screen.queryByText("Pick a model.")).toBeNull();
  });
});

describe("vcs", () => {
  it("shows all supported repository filters", () => {
    render(<FilterList defs={REPO_FILTERS} vcs="GITHUB" map={{}} onChange={() => {}} advancedOpen onToggleAdvanced={() => {}} />);
    expect(screen.getByText("Star count")).toBeTruthy();
    expect(screen.getByText("GitHub topic")).toBeTruthy();
    expect(screen.queryByText(/Not available on/)).toBeNull();
  });
});

describe("language suggestions", () => {
  const java = findLanguage("Java");

  // `language: null` renders with no language at all.
  function showCodeFile(extensions: string[], { onChange = vi.fn(), language = java as Language | null } = {}) {
    render(
      <FilterList
        defs={PR_FILTERS}
        language={language ?? undefined}
        map={{ has_code_file_filter: { enabled: true, file_extensions: extensions } }}
        onChange={onChange}
        advancedOpen={false}
        onToggleAdvanced={() => {}}
      />,
    );
    return onChange;
  }

  it("offers the language's values next to a list the user edited", () => {
    const onChange = showCodeFile([".kt", "Test.java"]);
    expect(screen.getByText(/Suggested for Java: \.java/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Use" }));
    expect(onChange).toHaveBeenCalledWith("has_code_file_filter", { file_extensions: [".java"] });
  });

  it("stays quiet when the list already holds the suggestion", () => {
    showCodeFile([".java"]);
    expect(screen.queryByText(/Suggested for/)).toBeNull();
  });

  it("stays quiet without a known language", () => {
    showCodeFile([".kt"], { language: null });
    expect(screen.queryByText(/Suggested for/)).toBeNull();
  });

  it("labels each list of a two-list filter", () => {
    render(
      <FilterList
        defs={REPO_FILTERS}
        language={findLanguage("TypeScript")}
        map={{ contains_file_filter: { enabled: true, contains_all_files: ["build.gradle.kts"], contains_at_least_one_files: [] } }}
        onChange={() => {}}
        advancedOpen
        onToggleAdvanced={() => {}}
      />,
    );
    expect(screen.getByText(/Suggested for TypeScript: All of package\.json, tsconfig\.json ·/)).toBeTruthy();
  });
});

describe("an empty list beside a filled one", () => {
  const placeholders = () => screen.getAllByRole("combobox").map((input) => (input as HTMLInputElement).placeholder);

  it("reads as not required", () => {
    show({ has_dependency_filter: { enabled: true, has_all_dependencies: [], has_at_least_one_dependencies: ["junit"] } });
    expect(placeholders()[0]).toBe("None required");
  });

  it("keeps the usual placeholder when every list is empty", () => {
    show({ has_dependency_filter: { enabled: true, has_all_dependencies: [], has_at_least_one_dependencies: [] } });
    expect(placeholders()).not.toContain("None required");
  });
});

describe("collapsed advanced filters", () => {
  it("count the enabled ones that differ from the language's suggestion", () => {
    render(
      <FilterList
        defs={REPO_FILTERS}
        language={findLanguage("Java")}
        map={{ contains_file_filter: { enabled: true, contains_all_files: ["build.gradle.kts"], contains_at_least_one_files: [] } }}
        onChange={() => {}}
        advancedOpen={false}
        onToggleAdvanced={() => {}}
      />,
    );
    expect(screen.getByText(/1 has a Java suggestion/)).toBeTruthy();
  });
});

describe("LanguageReviewNote", () => {
  it("offers to use the suggestions for the differing filters", () => {
    const onUse = vi.fn();
    render(<LanguageReviewNote review={{ language: "Java", differing: ["Has test file"], unsuggested: [], patterns: null }} onUseSuggestions={onUse} />);
    expect(screen.getByText(/Has test file differs from the Java suggestions/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Use the suggestions" }));
    expect(onUse).toHaveBeenCalledOnce();
  });

  it("names the filters still on another language's values and the patterns to check", () => {
    render(
      <LanguageReviewNote
        review={{
          language: "Zig",
          differing: [],
          unsuggested: [{ from: "Kotlin", filters: ["Contains files", "Has code file", "Has test file"] }],
          patterns: { from: "Kotlin", filters: ["Has dependency"] },
        }}
        onUseSuggestions={() => {}}
      />,
    );
    expect(screen.getByText(/No Zig suggestion for Contains files, Has code file and Has test file: they still hold Kotlin's values/)).toBeTruthy();
    expect(screen.getByText(/The patterns in Has dependency were set for Kotlin/)).toBeTruthy();
  });
});

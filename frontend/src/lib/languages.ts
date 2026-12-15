// What the language-dependent filters are set to when the repository language changes. Every entry is
// only a starting point: a value the user has edited is never replaced (see `commitLanguage` in config.ts).
export interface Language {
  name: string;
  /** has_code_file_filter / has_test_file_filter. Test files are told apart by path, not extension. */
  extensions: string[];
  /** contains_file_filter. Absent for a language with no build file to look for. */
  buildFiles?: { all: string[]; atLeastOne: string[] };
  /** file_content_matches_filter: the files that declare the project's dependencies. */
  manifests?: string[];
}

const GRADLE_OR_MAVEN = ["pom.xml", "build.gradle", "build.gradle.kts"];

// The first ten are the common SWE-bench targets; the rest follow alphabetically, as in the language dropdown.
export const LANGUAGES: Language[] = [
  {
    name: "Kotlin",
    extensions: [".kt", ".kts"],
    buildFiles: { all: ["build.gradle.kts"], atLeastOne: [] },
    manifests: ["build.gradle.kts", "build.gradle"],
  },
  { name: "Java", extensions: [".java"], buildFiles: { all: [], atLeastOne: GRADLE_OR_MAVEN }, manifests: GRADLE_OR_MAVEN },
  {
    name: "Python",
    extensions: [".py"],
    buildFiles: { all: [], atLeastOne: ["pyproject.toml", "setup.py", "requirements.txt"] },
    manifests: ["pyproject.toml", "setup.py", "setup.cfg", "requirements.txt"],
  },
  {
    name: "TypeScript",
    extensions: [".ts", ".tsx"],
    buildFiles: { all: ["package.json", "tsconfig.json"], atLeastOne: [] },
    manifests: ["package.json"],
  },
  {
    name: "JavaScript",
    extensions: [".js", ".jsx", ".mjs", ".cjs"],
    buildFiles: { all: ["package.json"], atLeastOne: [] },
    manifests: ["package.json"],
  },
  { name: "Go", extensions: [".go"], buildFiles: { all: ["go.mod"], atLeastOne: [] }, manifests: ["go.mod"] },
  { name: "Rust", extensions: [".rs"], buildFiles: { all: ["Cargo.toml"], atLeastOne: [] }, manifests: ["Cargo.toml"] },
  {
    name: "C++",
    extensions: [".cpp", ".cc", ".cxx", ".hpp", ".hh", ".h"],
    buildFiles: { all: [], atLeastOne: ["CMakeLists.txt", "Makefile", "meson.build"] },
    manifests: ["CMakeLists.txt", "conanfile.txt", "conanfile.py", "vcpkg.json"],
  },
  {
    name: "C#",
    extensions: [".cs"],
    // Suffixes, so ".csproj" matches any project file.
    buildFiles: { all: [".csproj"], atLeastOne: [] },
    manifests: [".csproj", "Directory.Packages.props", "packages.config"],
  },
  {
    name: "C",
    extensions: [".c", ".h"],
    buildFiles: { all: [], atLeastOne: ["CMakeLists.txt", "Makefile", "meson.build", "configure.ac"] },
    manifests: ["CMakeLists.txt", "meson.build", "configure.ac"],
  },
  {
    name: "Clojure",
    extensions: [".clj", ".cljs", ".cljc"],
    buildFiles: { all: [], atLeastOne: ["project.clj", "deps.edn"] },
    manifests: ["project.clj", "deps.edn"],
  },
  { name: "CSS", extensions: [".css", ".scss", ".sass", ".less"] },
  { name: "Dart", extensions: [".dart"], buildFiles: { all: ["pubspec.yaml"], atLeastOne: [] }, manifests: ["pubspec.yaml"] },
  { name: "Elixir", extensions: [".ex", ".exs"], buildFiles: { all: ["mix.exs"], atLeastOne: [] }, manifests: ["mix.exs"] },
  { name: "Groovy", extensions: [".groovy"], buildFiles: { all: [], atLeastOne: GRADLE_OR_MAVEN }, manifests: GRADLE_OR_MAVEN },
  {
    name: "Haskell",
    extensions: [".hs"],
    buildFiles: { all: [], atLeastOne: [".cabal", "stack.yaml", "package.yaml"] },
    manifests: [".cabal", "package.yaml"],
  },
  { name: "HTML", extensions: [".html", ".htm"] },
  { name: "Julia", extensions: [".jl"], buildFiles: { all: ["Project.toml"], atLeastOne: [] }, manifests: ["Project.toml"] },
  {
    name: "Objective-C",
    extensions: [".m", ".mm", ".h"],
    // An .xcodeproj is a directory, and only files are matched, so its project.pbxproj stands in for it.
    buildFiles: { all: [], atLeastOne: ["Podfile", "project.pbxproj", "Package.swift"] },
    manifests: ["Podfile", "Package.swift"],
  },
  {
    name: "Perl",
    extensions: [".pl", ".pm", ".t"],
    buildFiles: { all: [], atLeastOne: ["Makefile.PL", "Build.PL", "cpanfile", "dist.ini"] },
    manifests: ["cpanfile", "Makefile.PL", "Build.PL", "dist.ini"],
  },
  { name: "PHP", extensions: [".php"], buildFiles: { all: ["composer.json"], atLeastOne: [] }, manifests: ["composer.json"] },
  { name: "PowerShell", extensions: [".ps1", ".psm1", ".psd1"] },
  { name: "R", extensions: [".R", ".r"], buildFiles: { all: ["DESCRIPTION"], atLeastOne: [] }, manifests: ["DESCRIPTION"] },
  { name: "Ruby", extensions: [".rb"], buildFiles: { all: [], atLeastOne: ["Gemfile", ".gemspec"] }, manifests: ["Gemfile", ".gemspec"] },
  {
    name: "Scala",
    extensions: [".scala", ".sc"],
    buildFiles: { all: [], atLeastOne: ["build.sbt", "build.sc", "pom.xml", "build.gradle"] },
    manifests: ["build.sbt", "build.sc", "pom.xml", "build.gradle"],
  },
  { name: "Shell", extensions: [".sh", ".bash", ".zsh"] },
  { name: "SQL", extensions: [".sql"] },
  {
    name: "Swift",
    extensions: [".swift"],
    buildFiles: { all: [], atLeastOne: ["Package.swift", "Podfile", "project.pbxproj"] },
    manifests: ["Package.swift", "Podfile"],
  },
];

// The language input is free text, matched case-insensitively the way GitHub search matches it.
export function findLanguage(name: string): Language | undefined {
  const key = name.trim().toLowerCase();
  return key ? LANGUAGES.find((l) => l.name.toLowerCase() === key) : undefined;
}

const unique = (values: string[]) => [...new Set(values)];

export const LANGUAGE_EXTENSIONS = unique(LANGUAGES.flatMap((l) => l.extensions));

export const LANGUAGE_BUILD_FILES = unique(
  LANGUAGES.flatMap((l) => [...(l.buildFiles?.all ?? []), ...(l.buildFiles?.atLeastOne ?? []), ...(l.manifests ?? [])]),
);

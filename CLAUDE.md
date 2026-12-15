# Benchmark Collection

A collection system for gathering benchmark tasks from software repositories.
It has a core module in the `core/src` folder, and a `collection-pipeline` module that contains a pipeline which uses the APIs in the core module to collect tasks at scale

## Steps
The pipeline is divided into the following steps:

1. Repository search: Finding relevant repositories matching the search criteria
2. Code change search: Finding relevant code changes(PRs/Commits) in the found repositories
3. Task extraction: Extracting tasks from the found code changes
4. Execution validation: Creating an execution environment for these tasks and validating that they have fail-to-pass tests.

# IMPORTANT:

- ALWAYS ask questions if you are not sure. DO NOT MAKE GUESSES.

## After making code changes
Always run the verification tests before considering a task done.

## Code style
Do not write comments that only restate what the code obviously does. A doc comment that merely repeats a class or function's name (e.g. "Keeps repositories that declare the required dependencies" on `HasDependencyFilter`, or "Counts the total lines of source code using cloc" on `countLinesOfCodeWithCloc`) adds noise without conveying anything not already clear from the signature. Only write comments that explain the non-obvious: the *why*, tricky edge cases, gotchas, or context not visible in the code.

If a user removes a comment manually, do not add it back.


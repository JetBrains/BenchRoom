# Engenieering guidelines
You have been given a task to complete. Do the following:

1. Read the task carefully and ask questions to resolve any ambiguities. Check your skills and CLAUDE.md to gather context about the project if necessary.
2. Read the `write-code`, `run-tests` and `write-tests` skills.
3. Go step by step. Write a small bit of code, write tests and run them to verify that it works, and repeat until the task is complete.
4. If at any point something isnt clear due to ambiguity that did not come up at the start, ask again.
5. Run all relevant test at the end to verify your implementation.
6Report the changes you made and why you made them.

# Coding guidelines:

## Functions

- **IMPORTANT:** Keep functions small and focused. Separate high-level logic from low-level details.
- If an existing function grows big because of your changes, extract parts of the function into new functions.
- Avoid long parameter lists. If you have a lot of parameters that are closely related, consider grouping them in a data structure

## Comments
- Try to avoid writing comments and instead, keep the code as self-explanatory as possible.
- Only write comments if something is unintuitive but cannot be refactored for some reason.

# Running tests

There are three test configurations in this project:
- `test`, which is the default configuration and should be used in most cases.
- `testLocal`, which runs all normal AND docker related tests. Use this configuration if you need to run tests marked with `@Tag("docker")`. Many tests in the `docker` and `agent.micro.execution` modules use this tag.
- `testAll`, which runs all tests. Only use this configuration if you need to run tests marked with `@Tag("external")`. Most tests in the `vcs` submodule use this tag.

ONLY run `testAll` and `testLocal` if its really necessary, as they are quite slow.

# IMPORTANT:

- ALWAYS ask questions if you are not sure. DO NOT MAKE GUESSES.

# Benchmark Collection Project Context

A collection system for gathering benchmark tasks from software repositories.
It has a `core` module and a `collection-pipeline` module that uses the core APIs to collect tasks at scale.

## Steps
The pipeline is divided into the following steps:

1. Repository search: Finding relevant repositories matching the search criteria
2. Code change search: Finding relevant code changes(PRs/Commits) in the found repositories
3. Task extraction: Extracting tasks from the found code changes
4. Execution validation: Creating an execution environment for these tasks and validating that they have fail-to-pass tests.

## After making code changes
Always run the verification tests before considering a task done.

## How execution validation works
Execution validation is a crucial part of validating an SWE-Bench task. We need to make sure that the tests are executable, and that fail-to-pass tests exist.
We use an AI agent (`ExecutionValidationAgent`) to do this. The `ExecutionValidator` calls this agent to validate the task.
The agent uses the `ExecutionValidationStrategy` under the to determine how to validate the task. This strategy contains the following steps:

## Orchestrator module

A lightweight orchestration layer for the benchmark collection pipeline. It provides a REST API
to start pipeline runs, tracks their progress through search → generation → validation stages,
and can schedule parallel validation jobs through an operator-configured TeamCity instance.

# Test writing guidelines

## Avoid duplication in test setup
- If the same mock setup (e.g. `coEvery { ... }`) is needed in most tests, put it in `@BeforeEach` setUp rather than repeating it in every test.
- Tests that need a different behaviour can override the mock locally.

## Use named constants for repeated literals
- Declare string/value constants (e.g. in a `companion object`) for values that appear in more than one test.
- This makes future renames a one-line change and makes the intent of each value clear.

```kotlin
// Good
companion object {
    private const val PRESET_NAME = "my-preset"
    private const val COLLECTION_TAG = "my-tag"
    private const val TC_BUILD_ID = "tc-build-1"
}

// Bad – "my-config" and "tc-build-1" are copy-pasted into every test
coEvery { teamCityClient.triggerSearchBuild(any()) } returns "tc-build-1"
configRepo.create("my-config", null)
```

# BenchRoom — Benchmark Collection Pipeline

BenchRoom is a research codebase for discovering repositories and code changes, generating task records, and validating tasks in Docker containers.

This is a **source-only snapshot**, not a supported runnable release. Some model identifiers remain unresolved, so the project is not expected to compile or run as-is. No credentials or service deployments are provided.

## Intended use

BenchRoom is meant for building benchmark tasks that evaluate software-engineering tools. It is not a tool for collecting training data.

BenchRoom does not check whether you are allowed to collect from a repository. Before you collect from one, verify yourself that its license and the terms of the service that hosts it allow what you plan to do with the code, issue text, and discussions you collect.

## Functionality

The main use case is for collecting SWE-like tasks based on changes and resolved issues.
The source includes implementations for:
- Projects in three languages: **Java**, **Kotlin** and **Python**(Early stage)
- Creating tasks from Commits and Pull Requests
- GitHub repositories with GitHub issues; YouTrack and Jira issue providers can be configured per preset.
- Filtering projects based on:
  - Language
  - Activity
  - Build system
  - (Only GitHub) Stars
  - (Only GitHub) Topics
  - etc.
- Filtering changes(commits/PRs) based on:
  - Complexity
  - SWE-Bench compatibility
  - Test coverage
  - etc.

## Getting Started
- The repository is a source-only snapshot and currently has no supported build or run instructions.
- A future external build will need JDK 21, Gradle dependency resolution from public repositories, and a LiteLLM-compatible service configured with `LITELLM_BASE_URL` and `LITELLM_API_KEY`.
- Search currently retains GitHub VCS support and requires an operator-provided `GITHUB_TOKEN`. YouTrack requires a configured instance URL in the preset and an operator-provided token; Jira can be configured separately.
- Local execution validation requires a Docker daemon. Worker code is included, but no worker process, registry, model service, or TeamCity deployment is supplied or started automatically.
- The placeholder values in `core/src/main/resources/config/env.secret.example.properties` are examples only; replace them with credentials for services you operate, and never commit real values.

## Build and run status

This snapshot is not a runnable release and has no supported launch commands. Some model references remain unresolved. Rebuilding the project requires selecting model identifiers and documenting and testing the resulting provider configuration.

See [the collection configuration guide](docs/collection-pipeline-config.md) for the current configuration structure; it does not make this snapshot runnable.

## Known limitations

These matter to anyone who rebuilds the code and operates it with their own credentials.

- **Fallback credentials are not tied to a destination.** The orchestrator can hold fallback values for `LITELLM_API_KEY`, `LITELLM_BASE_URL`, `YOUTRACK_TOKEN`, and `GITHUB_TOKEN`, which it uses when a run request leaves them out. Each value is resolved on its own. A request that supplies only a LiteLLM base URL is therefore served with the server's fallback key at that URL, and the fallback YouTrack token is used with whichever YouTrack URL the run's preset names. Configure fallback values only on an instance where every caller is trusted.
- **Authentication is off by default.** With `AUTH_ENABLED=false`, every API request is attributed to one development user and can use the fallback credentials. This mode is for local development only; the bundled Docker Compose file publishes its ports on the loopback interface for that reason. See the [authentication notes](docs/orchestrator/authentication.md).

## The general collection workflow
The following order represents the end-to-end experience of the user, starting from searching for repos, to find PRs, and performing execution-based validation (to find failing and passing tests after code patch application), and finally save it in the JSON file.

1. **Repository Search** 
  - The system can find specific projects. For example, we can find projects with the following properties.
    - high stars 
    - main language Java,
    - has `pom.xml` in the root of the project
    - has commits in the main branch at least in the past year
    - has closed pull requests in the past three years.
  - Alternatively, the system can fetch a specific list of repositories by providing their owner and name in the configuration.
  - The output will be a list of projects which will be shown to you by the agent.
2. **Find Candidate PRs/Commits**
   - After finding suitable repositories, we can find PRs/commits that are suitable for the desired benchmark
   - This api performs various static and inexpensive AI-based (using smaller models) filters to find the PRs that are good candidates to become a task in an SWE-like benchmark.
   - These filters are implemented based on the methodology explained in the original [SWE-Bench paper](https://arxiv.org/pdf/2310.06770).
3. **Task Generator**
   - After selecting any PR/Commit, the system needs to collect the problem statement from the change and the issue resolved by it (e.g., `base_commit` and `problem_statement`).
   - It collects all information based on the methodology explained in the original [SWE-Bench paper](https://arxiv.org/pdf/2310.06770).
   - For a squash- or rebase-merged PR, `base_commit` is the target-branch commit the PR landed on, not necessarily the base ref reported by the provider; see the GitHub landed-base resolver in `core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/vcs/provider/github/`.
   - It is only responsible for collecting static data for a PR/commit. Execution-based fields like `FAIL_TO_PASS` tests will be collected by the execution validation.
   - The output will be an unvalidated task.
4. **Execution Validation Agent**
   - For each task provided by the the TaskGenerator, we can collect information about failing and passing tests before and after the code patch application.
   - It clones the project in a container, checkout to, and tries to set up the project (compile and run one of the simple test cases).
   - After that, it applies the test patch and runs the tests from it. Then, it collects lists of any failing tests.
   - next, it applies the code patch and re-runs the tests. This time it returns any tests that have been failing previously while it is passing after the code patch (`FAIL_TO_PASS`).
   - A task will be validated if at least one `FAIL_TO_PASS` is found. Otherwise, the agent will return `task is rejected`.
   - As suggested by the original SWE-paper, we reject any draft task in which the test from a test patch calls a new API that will be introduced by the code patch.
   - At this point, we do not collect `PASS_TO_PASS` tests files.
   - **Note:** This is the most time-taking part of the process. Depending on the size of the project, it may take several minutes.
   - When running this step for the first time, the agent will be even slower as it needs to build the docker image from the Dockerfile.
   - Validation may write local memory and generated artifacts; inspect those outputs before sharing them.
   - The output will be either **accepted task** or **rejected task**

## Developer Guides
- Documentation for adding a custom repository or PR filter can be found [here](docs/adding_filters.md)
- Documentation for adding a new build system dependency searcher can be found [here](docs/adding_project_metadata_provider.md)
- Documentation for adding a dockerfile to set up projects with a specific language can be found [here](docs/add_dockerfile.md)

## Cloning SSH-authenticated repositories
For repositories that require SSH, configure the clone method and agent key before running the collection pipeline:
1. Set the cloning method in [executionvalidation.json](collection-pipeline/src/main/resources/config/default/executionvalidation.json) to `ssh`
2. Make sure your ssh-agent is listening and has your ssh key configured [docs](https://linux.die.net/man/1/ssh-add) For example: `ssh-add ~/.ssh/id_rsa` if your key is located in `~/.ssh/id_rsa`
3. If you want to build the generated dockerfile, you need to set the `DOCKER_BUILDKIT` environment variable to `1`, and build with the flag `--ssh default` to set the ssh key as a build secret [docs](https://docs.docker.com/build/building/secrets/)

Treat generated Docker images as potentially containing repository contents and review permissions before sharing them. Do not rely on an image build to remove credentials or private history.

## Contributing, security, and license

- [CONTRIBUTING.md](CONTRIBUTING.md) describes the current state of the project and its extension points. [CONTRIBUTORS.md](CONTRIBUTORS.md) credits the people who worked on BenchRoom before it was published.
- [SECURITY.md](SECURITY.md) explains how to report a vulnerability.
- BenchRoom is released under the [MIT License](LICENSE). Some test fixtures contain material from other open-source projects under the Apache License 2.0; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

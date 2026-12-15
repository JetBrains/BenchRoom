# Extending the image bake

The image bake ([`ImageBaker`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/docker/content/ImageBaker.kt))
builds the task's validated Dockerfile, starts a fresh container, runs its setup and test commands, then scrubs and
checks the image before saving it. The current source-only snapshot is not a supported runnable release.

Before the container is committed,
[`prepareForCommit`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/docker/content/bake/PrepareForCommit.kt)
runs the shared steps in a fixed order and calls into two kinds of extension:

Credential scrubbing and image checks are defense-in-depth, not a guarantee that an image is safe
to share. Review generated images and their provenance before distributing them.

- **Build tools**, one [`BuildToolBakeSupport`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/docker/content/bake/BuildToolBakeSupport.kt)
  per supported tool (`GradleBakeSupport`, `MavenBakeSupport`). The bake selects the tools a project uses
  before the warm-up, from its root entries and test commands, and Gradle and Maven when it recognises none.
- **Docker in Docker**, [`DockerInDockerBake`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/docker/content/bake/DockerInDockerBake.kt).
  It is not a build tool: it applies when the image runs its own Docker daemon (`isDockerInDocker`), on top of
  whatever build tools the project uses.

The order:

1. Report test patch lines that add a dependency, from every build tool's `buildFile` and `dependencyLines`.
2. Docker in Docker: pre-pull the Dockerfile `FROM` images and save the image cache (non-fatal).
3. Delete the tools' `reportDirectories`, stray JUnit XML in their `outputTrees`, and IntelliJ `classpath.index` files.
4. Each tool's `beforeScrub`: Gradle installs its init scripts, Maven checks that its repository is not empty.
5. The credential scrub: run the tools' `stopCommands` (plus `docker-compose down`), remove generated `.env`
   files and every tool's `projectCredentialFiles`, `docker logout`, remove the common credential files and every
   tool's `credentialFiles`, then the tools' `runtimeState`, the daemon's state, the SSH agent's socket and the init
   script's marker. Credentials are removed for every registered tool, whether the project uses it or not, and a
   credential file that is still there afterwards fails the bake; a runtime path that cannot be removed, such as a
   mount point, is only reported.
6. Each tool's `afterScrub`: Maven installs its offline `settings.xml`, which the scrub removed.

Selected tools can also hook into the rest of the bake:

- `initScriptEnvironment`: more environment for the init script. It is decided from the test commands alone, before
  the container's files can be read.
- `beforeWarmUp`: after the selection, before the warm-up; the only hook that gets the credentials.
- `warmUpEnvironment` and `warmUpOutcome`: the environment of every warm-up command, and the tool's own reading of a
  failed command's output, ahead of the test output classifier.
- `scanForLeakedCredentials`: a scan of its own after the shared one, `verifyBeforeCommit` right before the commit,
  `commitChanges` for `docker commit --change`, and `committedImageCredentialNames` for the image check.

After the leak scan, the bake creates Harbor's runtime directories (`/logs/…`, `/tests`, `/solution`) owned by the
image's user, who cannot create them at grading when it is not root.

## Adding a credential

The credentials the init script needs are defined once, in `Credentials`
([`BakeCredentials.kt`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/docker/content/BakeCredentials.kt)):
a `CredentialDefinition` with its environment variable, the other spellings the committed image must not carry, and
`secret = false` for an identity such as a username, plus the `CredentialSource` it is read from. Adding one there
passes it to the init script and includes it in the image scrub/check paths. A generated script reads it through the
credential definition rather than duplicating the environment-variable name. Keep any credential-consuming command
scoped to the step that needs it, and review the resulting image before sharing it.

## Where things are

- Scripts: [`core/src/main/resources/bake`](../core/src/main/resources/bake), in `common/`, `docker/`, and one
  directory per build tool. Files a tool installs go into its `files/` directory. Scripts run with plain `bash`, fed
  through stdin, with `$WORK_DIR` set; they read everything else from environment variables the caller passes.
  Keep them clean under `shellcheck -s bash`.
- [`BakeSteps`](../core/src/main/kotlin/org/jetbrains/research/benchmark/assistant/docker/content/bake/BakeSteps.kt)
  is what a handler gets: `run` (logs only), `mustPass` (fails the bake on a non-zero exit), both as the image's user
  or another one such as root, `resolve` (a value printed by a script, read once per bake), values kept for the bake
  (`bake[key]`), `install`, and `home`.

## Adding a build tool

1. Add `resources/bake/<tool>/` with its scripts and files.
2. Add an `object <Tool>BakeSupport : BuildToolBakeSupport` next to `GradleBakeSupport`, with how to recognise the
   project and the lists above; override a hook only where the tool needs a step of its own.
3. Register it in `buildToolBakeSupports`, and add a case for it to `BuildToolSelectionTest`.
4. Add its test output classifier, see [add_dockerfile.md](add_dockerfile.md).

A step for one tool belongs in its handler: an `offline.gradle` in a Maven-only image would force `--offline` on
any incidental Gradle invocation, against a cache nothing warmed.

## Adding a shared step

Add the script under `resources/bake/common`, register it in `CommonScripts` with its timeout, and call it from
`prepareForCommit` at the position it has to run. A file that holds a credential is removed by the scrub;
anything written after the scrub (`afterScrub`) must not contain one.

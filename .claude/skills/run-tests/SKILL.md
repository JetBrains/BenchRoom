---
name: run-tests
description: Run tests in this project using the right configurations.
---

## Kotlin (Gradle)

There are three test configurations in this project:
- `test`, which is the default configuration and should be used in most cases.
- `testLocal`, which runs all normal AND docker related tests. Use this configuration if you need to run tests marked with `@Tag("docker")`. Many tests in the `docker` and `agent.micro.execution` modules use this tag.
- `testAll`, which runs all tests. Only use this configuration if you need to run tests marked with `@Tag("external")`. Most tests in the `vcs` submodule use this tag.

ONLY run `testAll` and `testLocal` if its really necessary, as they are quite slow.

## Frontend (Vitest)

The frontend suite is NOT part of Gradle — none of the configurations above run it.
For changes under `frontend/`, run:

```bash
cd frontend && npm test              # whole suite, ~0.5s
cd frontend && npx vitest run <path> # one file or directory
```

Also run `npm run typecheck` there: the tests live under `src`, so a test that no
longer compiles breaks the build.

`frontend/README.md` has the details, including the `// @vitest-environment jsdom`
docblock a DOM test needs and why `localStorage` is shimmed.
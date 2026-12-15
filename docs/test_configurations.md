# Test Configurations

## Backend (Gradle)

- `test` (default): Runs the normal test suite, excluding tests tagged `docker` or `external`.
- `testLocal`: Runs the normal suite plus Docker-related tests tagged `docker`; requires a working local Docker environment.
- `testAll`: Runs the full suite, including tests tagged `external`; use only when external-service tests are required.

## Frontend (Vitest)

The frontend has its own suite, outside Gradle — running `./gradlew test` does not
run it, and it does not need a JVM, a backend or Docker:

```bash
cd frontend
npm install   # once
npm test      # the whole suite
```

`npm run test:watch` re-runs affected tests on save, and `npx vitest run <path>`
narrows a run to one file or directory. `npm run typecheck` type-checks the tests
along with the rest of `src`.

See [frontend/README.md](../frontend/README.md#tests) for what is covered, how to
write a test that needs a DOM, and the Node/jsdom `localStorage` caveat.

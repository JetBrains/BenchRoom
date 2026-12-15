# BenchRoom — Orchestrator Frontend

A web UI for the orchestrator service. It includes run and collection views,
editable presets, a search/validation launcher, dataset downloads, and browser-local
settings. The UI's login controls and several service-backed actions are placeholders,
not an authentication or authorization system.

## Tech stack

- [React 18](https://react.dev/) + TypeScript
- [Vite](https://vitejs.dev/) for dev server and bundling

No state-management, data-fetching, routing or CSS libraries — a thin `fetch`
client (`src/api/client.ts`), a small polling hook (`src/hooks/useAsync.ts`), a
~40-line hash router (`src/lib/router.ts`) and a hand-written light theme
(`src/styles.css`) keep the surface area small.

## Running

The frontend talks to the orchestrator's REST API under `/api`. The backend does
**not** enable CORS, so in development Vite proxies `/api` to it. The proxy
target defaults to a **local** backend at `http://localhost:8080`; override it
with `VITE_ORCHESTRATOR_URL`.

```bash
cd frontend
npm install
npm run dev
```

Then open http://localhost:5173. This starts the frontend only; it does not start an
orchestrator or worker. The repository's backend is a source-only snapshot and is not
currently supported as a runnable service.

## Scripts

- `npm run dev` — start the dev server with API proxy
- `npm run build` — type-check and build for production into `dist/`
- `npm run preview` — preview the production build
- `npm run typecheck` — type-check only
- `npm test` — run the test suite once
- `npm run test:watch` — re-run tests on change

## Tests

[Vitest](https://vitest.dev/), configured in `vitest.config.ts` separately from
`vite.config.ts` (a test run wants neither the `/api` proxy nor the dev server's
log collector). Tests live next to what they cover, as `*.test.ts(x)`.

### Running them

Nothing has to be running: no dev server, no backend, no Docker. The suite never
touches the network — `fetch` is either unused or mocked — so it is safe to run
offline and finishes in about half a second.

```bash
cd frontend
npm install          # once
npm test             # the whole suite
npm run test:watch   # re-run affected tests on every save
```

Narrower runs go through Vitest's CLI directly:

```bash
npx vitest run src/lib/config.test.ts  # one file
npx vitest run src/hooks              # one directory
npx vitest run -t "round-trips"       # only tests whose name matches
npx vitest run --reporter=verbose     # every test name, and console output
```

The tests are type-checked too, since they sit under `src` and `tsconfig.json`
includes it: `npm run typecheck` and `npm run build` both cover them, so a test
that stops compiling breaks the build rather than being quietly skipped.

No coverage tooling is installed, so `--coverage` needs `@vitest/coverage-v8`
added first — run interactively, Vitest offers to install it; in CI or a pipe it
just reports the missing dependency.

### What is covered

What is worth testing here is the code that has to agree with something outside
the browser, and the code whose bugs are invisible until they bite:

- **`lib/config.ts`** — the preset ⇄ form ⇄ request-payload mapping. Field names
  are the backend's verbatim JSON names, so the tests pin the contract: the
  `type: "search"` discriminator, `has_all_dependencies`, the keys the backend
  silently ignores never being sent, nullable-vs-zero numbers, the cutoff floor,
  and a save → reload → save round trip through the camelCase/snake_case rename.
- **`lib/dataset.ts`** — the download claims to be byte-compatible with the
  pipeline's `writeTasksToJsonDataset`, which is only true if something checks
  it: stringified test-name lists, UTC `created_at`, code-unit ordering, escaped
  non-ASCII, omitted (not null) optional fields.
- **`lib/cache.ts`** — TTL, in-flight de-duplication, "keep serving the stale
  value when a refresh fails", `sessionStorage` hydration, the concurrency gate.
- **`hooks/useAsync.ts`** — the stale-response guard, which exists so that
  navigating between ids can't let a slow earlier request overwrite newer data.
- **`lib/settings.ts`, `lib/theme.ts`, `lib/router.ts`, `lib/stats.ts`,
  `lib/credentials.ts`, `util/format.ts`** — local stores, route parsing and the
  derived numbers the pages display.

### Writing a new one

The default environment is `node`, which keeps the pure-logic majority fast. A
test that needs a DOM — anything rendering a component, calling a hook, or
reaching for `localStorage` — opts in with a docblock on the **first line** of the
file:

```ts
// @vitest-environment jsdom
```

There are no Vitest globals, so import what you use: `import { describe, expect,
it, vi } from "vitest"`. React tests use `@testing-library/react`; call its
`cleanup()` in an `afterEach`, because the automatic cleanup only registers when
globals are enabled.

Modules with state at module scope (`lib/cache.ts`, `lib/settings.ts`,
`lib/theme.ts`) need `vi.resetModules()` plus a dynamic `await import(...)` per
test, or one test's writes seed the next one's initial state. `lib/theme.ts` also
runs its side effects while being imported, so a `matchMedia` fake has to be in
place first — see `src/lib/theme.test.ts`.

### Environment notes

`vitest.setup.ts` (wired in as `setupFiles`) replaces `localStorage` with
an in-memory store. Recent Node versions expose a `localStorage` global of their
own — unflagged on the Node 25 this was written against — and it wins over the one
jsdom installs. Started without `--localstorage-file` it is an empty object with
no storage methods on it at all, so any use throws, and even *reading* a property
off it makes Node print a warning. jsdom's real implementation is unreachable
past it, which is why the shim replaces the global outright rather than testing it
first. `sessionStorage` is unaffected and stays jsdom's.

For the same reason jsdom is pinned to `^26`: jsdom 30 hands storage off to Node's
native implementation, and its supported-Node range does not include 25 either.

`TZ` is pinned to `UTC` in the config so the date assertions in
`util/format.test.ts` can be written out literally instead of being recomputed
from whatever zone the machine is in.

## Layout

```
src/
  api/         REST client and backend types
  app/         cross-page context (toast, launcher, share, help)
  lib/         hash router, config <-> form mapping, local settings store, stats
  hooks/       useAsync polling hook
  pages/       Login, Runs, RunDetail, Presets, PresetEditor, Datasets, DatasetDetail, Settings
  components/  NewRunDialog, ShareDialog, QuickGuide, shell/Header, ui/ primitives
  util/        formatting helpers
  styles.css   the light design system (tokens + component classes)
```

## Backend endpoints used

- `GET  /api/runs?limit=` — list runs (grouped by dataset/collection)
- `GET  /api/runs/{id}` — run detail
- `GET  /api/runs/{id}/jobs` — validation builds for a run
- `POST /api/runs/search`, `POST /api/runs/validation` — start runs (tokens sent as `settings`); validation takes the first pending tasks or the ones chosen in the run dialog
- `GET  /api/task-instances/collection/{id}` — tasks + derived progress/stats
- `GET  /api/task-instances/collection/{id}/validation-candidates` — the tasks to choose from: the pending ones a new validation run may take
- `GET  /api/collections/{id}/dataset[?status=SUCCESS]` — the JSON download; `?format=harbor` the
  Harbor zip, after `GET /api/collections/{id}/dataset/harbor-check` found nothing that can't be converted
- `GET/POST/PUT/DELETE /api/presets` — presets; `GET /api/presets/built-in` — the built-in presets a new preset or run can start from; `GET /api/runs/{id}/config` — the config a run was started with

The preset editor maps to the **real** config JSON (`main`, `commitSearch`,
`prSearch`, `repoSearch`, `taskGeneration`, `executionValidation`, `docker`),
using verbatim field names — including fixes over the previous UI (e.g. repo
dependencies use `has_all_dependencies`, and run-level / quality-gate keys the
backend ignores are no longer sent).

## Current limitations

The UI uses the API endpoints listed above where available. These parts are
placeholders or have limited behavior:

- **Login** — a client-side placeholder; it does not authenticate a user or protect API access.
- **Settings tokens** — stored in browser `localStorage` and attached to run
  requests; they are not account-scoped, so use only a local development browser profile.
- **Preset tags & per-preset launch defaults** — stored in `localStorage`.
- **Run progress** — the UI combines the available run, build, and task status responses.
- **Stop / rerun-on-server / run logs** — controls are not fully wired; "Re-run" re-opens the
  launcher prefilled from the run, while "Stop" is a no-op notice.
- **Datasets** — the UI groups runs by their collections rather than providing a separate dataset browser.
- **Sharing (tag + password)**, **scope My/Shared/Everyone**, per-task
  **novelty/dedup** — no backend data; shown as previews / notes.

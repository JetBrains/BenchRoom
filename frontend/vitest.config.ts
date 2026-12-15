import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

// Separate from vite.config.ts on purpose: the dev server's log collector and
// `/api` proxy have no place in a test run, and most of the suite is pure
// TypeScript that needs no DOM at all.
export default defineConfig({
  plugins: [react()],
  test: {
    // Node by default — only the tests that touch localStorage / sessionStorage /
    // React opt into jsdom with a `@vitest-environment jsdom` docblock, which
    // keeps the pure-logic files (the bulk of the suite) fast.
    environment: "node",
    include: ["src/**/*.test.{ts,tsx}"],
    // The date formatters in src/util/format.ts render in the ambient zone, so
    // pinning it is what lets the expected strings be written out literally.
    env: { TZ: "UTC" },
    setupFiles: ["./vitest.setup.ts"],
    // Module-level state (the cache's entries map, the settings stores) is what
    // several tests are about, so files must not share a module registry.
    isolate: true,
  },
});

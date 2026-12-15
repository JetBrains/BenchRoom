import { defineConfig, type Plugin } from "vite";
import react from "@vitejs/plugin-react";
import type { IncomingMessage, ServerResponse } from "node:http";
import fs from "node:fs";
import path from "node:path";

// The orchestrator backend does not enable CORS, so during development we proxy
// all `/api` requests to it. Defaults to the deployed instance; override with
// VITE_ORCHESTRATOR_URL (e.g. http://localhost:8080 for a local backend).
const ORCHESTRATOR_URL = process.env.VITE_ORCHESTRATOR_URL ?? "http://localhost:8080";

// Dev-server plugin that receives client log entries (POST /__log) and appends
// them to frontend/logs/frontend-<date>.log. This only runs under the Vite dev
// (and preview) server; in a production nginx build the endpoint is absent and
// the client logger fails silently.
function logCollector(): Plugin {
  function handle(root: string) {
    const logsDir = path.join(root, "logs");
    return (req: IncomingMessage, res: ServerResponse, next: () => void) => {
      if (req.method !== "POST") return next();
      let body = "";
      req.on("data", (chunk) => {
        body += chunk;
      });
      req.on("end", () => {
        try {
          const entry = JSON.parse(body || "{}") as Record<string, unknown>;
          const timestamp = String(entry.timestamp ?? new Date().toISOString());
          const level = String(entry.level ?? "info").toUpperCase();
          const message = String(entry.message ?? "");
          const detail =
            entry.detail === undefined ? "" : ` ${JSON.stringify(entry.detail)}`;
          const line = `${timestamp} [${level}] ${message}${detail}\n`;

          fs.mkdirSync(logsDir, { recursive: true });
          const day = timestamp.slice(0, 10);
          fs.appendFileSync(path.join(logsDir, `frontend-${day}.log`), line);
          res.statusCode = 204;
          res.end();
        } catch {
          res.statusCode = 400;
          res.end();
        }
      });
    };
  }

  return {
    name: "log-collector",
    configureServer(server) {
      server.middlewares.use("/__log", handle(server.config.root));
    },
    configurePreviewServer(server) {
      server.middlewares.use("/__log", handle(server.config.root));
    },
  };
}

export default defineConfig({
  plugins: [react(), logCollector()],
  server: {
    port: 5173,
    proxy: {
      "/api": {
        target: ORCHESTRATOR_URL,
        changeOrigin: true,
      },
    },
  },
});

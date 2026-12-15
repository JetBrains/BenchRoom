// Lightweight client logger. Each entry is POSTed to the dev server's /__log
// endpoint, which appends it to frontend/logs/ (see vite.config.ts). Sending is
// best-effort: failures (e.g. the endpoint is absent in a production build) are
// swallowed so logging never disrupts the app. Entries are also mirrored to the
// browser console for local visibility.

type LogLevel = "info" | "warn" | "error";

interface LogEntry {
  level: LogLevel;
  message: string;
  detail?: unknown;
  timestamp: string;
  url: string;
}

const ENDPOINT = "/__log";

// Errors don't survive JSON.stringify (they serialize to `{}`), so unwrap them.
function serialize(value: unknown): unknown {
  if (value instanceof Error) {
    return { name: value.name, message: value.message, stack: value.stack };
  }
  return value;
}

function send(entry: LogEntry): void {
  try {
    void fetch(ENDPOINT, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(entry),
      keepalive: true,
    }).catch(() => {});
  } catch {
    // Never let logging throw.
  }
}

function record(level: LogLevel, message: string, detail?: unknown): void {
  const entry: LogEntry = {
    level,
    message,
    detail: detail === undefined ? undefined : serialize(detail),
    timestamp: new Date().toISOString(),
    url: window.location.href,
  };

  const consoleFn =
    level === "error" ? console.error : level === "warn" ? console.warn : console.log;
  consoleFn(`[${level}]`, message, detail ?? "");

  send(entry);
}

export const logger = {
  info: (message: string, detail?: unknown) => record("info", message, detail),
  warn: (message: string, detail?: unknown) => record("warn", message, detail),
  error: (message: string, detail?: unknown) => record("error", message, detail),
};

// Capture otherwise-unhandled errors so they reach the log file too.
export function installGlobalLogging(): void {
  window.addEventListener("error", (event) => {
    record("error", event.message || "Uncaught error", {
      filename: event.filename,
      lineno: event.lineno,
      colno: event.colno,
      stack: event.error instanceof Error ? event.error.stack : undefined,
    });
  });

  window.addEventListener("unhandledrejection", (event) => {
    record("error", "Unhandled promise rejection", serialize(event.reason));
  });
}

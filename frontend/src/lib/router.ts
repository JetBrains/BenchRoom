import { useEffect, useState } from "react";
import { DEFAULT_PRESET_NAME } from "../api/types";

// A tiny hash-based router. Hash routing means deep links and back/forward work
// without any reverse-proxy path config (the SPA fallback already serves
// index.html, and the hash never reaches the server). Keeps the zero-dependency
// spirit of the original UI.
//
// Routes:
//   #/                        -> runs
//   #/runs
//   #/runs/:id                -> run detail
//   #/presets
//   #/presets/new             -> preset editor (create from the default preset)
//   #/presets/new/:builtIn    -> preset editor (create from another built-in preset)
//   #/presets/:id             -> preset editor (edit)
//   #/datasets
//   #/datasets/:id            -> dataset detail
//   #/settings

export type Page =
  | { name: "runs" }
  | { name: "run"; id: string }
  | { name: "presets" }
  // `builtIn` names the built-in preset (GET /presets/built-in) the new preset starts from; the default one has
  // the bare link.
  | { name: "presetNew"; builtIn: string }
  | { name: "presetEdit"; id: string }
  | { name: "datasets" }
  | { name: "dataset"; id: string }
  | { name: "settings" };

// decodeURIComponent throws on a malformed escape, and a link that was hand-typed
// or mangled in transit can easily carry one ("#/runs/100%", "%zz", a truncated
// "%e0%a4"). parse() runs in useRoute's useState initializer, so a throw here is a
// throw during render: with no error boundary above it that blanks the page, and
// since the bad hash survives a reload the page stays blank. Handing back the raw
// segment keeps the deep link's intent and pushes the failure somewhere that is
// already handled — the page just won't find that id.
function decodeId(segment: string): string {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

function parse(hash: string): Page {
  const path = hash.replace(/^#/, "").replace(/^\/+/, "");
  const parts = path.split("/").filter(Boolean);

  if (parts.length === 0) return { name: "runs" };

  switch (parts[0]) {
    case "runs":
      return parts[1] ? { name: "run", id: decodeId(parts[1]) } : { name: "runs" };
    case "presets":
      if (!parts[1]) return { name: "presets" };
      if (parts[1] === "new") return { name: "presetNew", builtIn: parts[2] ? decodeId(parts[2]) : DEFAULT_PRESET_NAME };
      return { name: "presetEdit", id: decodeId(parts[1]) };
    case "datasets":
      return parts[1] ? { name: "dataset", id: decodeId(parts[1]) } : { name: "datasets" };
    case "settings":
      return { name: "settings" };
    default:
      return { name: "runs" };
  }
}

export function pageToHash(page: Page): string {
  switch (page.name) {
    case "runs":
      return "#/runs";
    case "run":
      return `#/runs/${encodeURIComponent(page.id)}`;
    case "presets":
      return "#/presets";
    case "presetNew":
      return page.builtIn === DEFAULT_PRESET_NAME ? "#/presets/new" : `#/presets/new/${encodeURIComponent(page.builtIn)}`;
    case "presetEdit":
      return `#/presets/${encodeURIComponent(page.id)}`;
    case "datasets":
      return "#/datasets";
    case "dataset":
      return `#/datasets/${encodeURIComponent(page.id)}`;
    case "settings":
      return "#/settings";
  }
}

export function navigate(page: Page): void {
  const hash = pageToHash(page);
  if (window.location.hash !== hash) {
    window.location.hash = hash;
  }
}

export function useRoute(): Page {
  const [page, setPage] = useState<Page>(() => parse(window.location.hash));
  useEffect(() => {
    const onChange = () => setPage(parse(window.location.hash));
    window.addEventListener("hashchange", onChange);
    return () => window.removeEventListener("hashchange", onChange);
  }, []);
  return page;
}

// Fixed formats rather than the visitor's locale: a numeric month reads as
// either May 8 or 5 August depending on where the reader is from, and 24-hour
// time needs no am/pm. Times stay in the browser's zone.
const OPTS: Intl.DateTimeFormatOptions = { hour: "2-digit", minute: "2-digit", hourCycle: "h23" };
const TIME = new Intl.DateTimeFormat("en-GB", OPTS);
const DAY_MONTH = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short" });
const DAY_MONTH_YEAR = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric" });
const FULL = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric", ...OPTS });

/** Full point in time, e.g. "5 Aug 2026, 16:27". */
export function formatTimestamp(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return FULL.format(date);
}

// Compact "today 17:39" / "25 Jul 16:51" style used across the run and dataset
// lists. The year only appears once it stops being the current one, where its
// absence would be misleading rather than merely terse.
export function formatRelative(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const now = new Date();
  const time = TIME.format(date);
  const sameDay =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate();
  if (sameDay) return `today ${time}`;
  const day = date.getFullYear() === now.getFullYear() ? DAY_MONTH.format(date) : DAY_MONTH_YEAR.format(date);
  return `${day} ${time}`;
}

export function shortId(id: string, head = 8): string {
  return id.length > head ? `${id.slice(0, head)}…` : id;
}

// Thousands separators for the big stat numbers in the mockup ("1,240").
export function formatNumber(value: number): string {
  return value.toLocaleString("en-US");
}

export function pct(part: number, total: number): number {
  if (total <= 0) return 0;
  return Math.round((part / total) * 100);
}

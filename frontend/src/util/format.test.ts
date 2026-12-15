import { describe, expect, it, vi } from "vitest";
import { formatNumber, formatRelative, formatTimestamp, pct, shortId } from "./format";

describe("formatTimestamp", () => {
  it("renders a fixed en-GB day/month/year and 24-hour time", () => {
    expect(formatTimestamp("2026-08-05T16:27:00Z")).toBe("5 Aug 2026, 16:27");
  });

  it("uses h23, so midnight is 00 rather than 24", () => {
    expect(formatTimestamp("2026-08-05T00:05:00Z")).toBe("5 Aug 2026, 00:05");
  });

  it("passes an unparseable value through instead of showing Invalid Date", () => {
    expect(formatTimestamp("not-a-date")).toBe("not-a-date");
  });
});

describe("formatRelative", () => {
  function at(now: string, iso: string): string {
    vi.useFakeTimers({ now: new Date(now) });
    try {
      return formatRelative(iso);
    } finally {
      vi.useRealTimers();
    }
  }

  it("says today for a timestamp on the current date", () => {
    expect(at("2026-08-13T20:00:00Z", "2026-08-13T17:39:00Z")).toBe("today 17:39");
  });

  it("drops the year within the current year", () => {
    expect(at("2026-08-13T20:00:00Z", "2026-07-25T16:51:00Z")).toBe("25 Jul 16:51");
  });

  it("keeps the year once it is no longer the current one", () => {
    expect(at("2026-01-02T09:00:00Z", "2025-12-31T23:10:00Z")).toBe("31 Dec 2025 23:10");
  });

  // A same-day check on the date alone would call last December "today" every year.
  it("does not call the same day of a different year today", () => {
    expect(at("2026-08-13T20:00:00Z", "2025-08-13T17:39:00Z")).toBe("13 Aug 2025 17:39");
  });

  it("passes an unparseable value through", () => {
    expect(at("2026-08-13T20:00:00Z", "")).toBe("");
  });
});

describe("shortId", () => {
  it("truncates with an ellipsis past the head length", () => {
    expect(shortId("0123456789abcdef")).toBe("01234567…");
  });

  it("leaves an id that is exactly the head length alone", () => {
    expect(shortId("01234567")).toBe("01234567");
  });

  it("honours a custom head length", () => {
    expect(shortId("0123456789", 4)).toBe("0123…");
  });
});

describe("formatNumber", () => {
  it("groups thousands", () => {
    expect(formatNumber(1240)).toBe("1,240");
    expect(formatNumber(1_000_000)).toBe("1,000,000");
  });

  it("leaves small numbers unpunctuated", () => {
    expect(formatNumber(0)).toBe("0");
    expect(formatNumber(999)).toBe("999");
  });
});

describe("pct", () => {
  it("rounds to whole percents", () => {
    expect(pct(1, 3)).toBe(33);
    expect(pct(2, 3)).toBe(67);
  });

  // Every progress bar divides by a total that starts out empty.
  it("is 0 rather than NaN for an empty total", () => {
    expect(pct(0, 0)).toBe(0);
    expect(pct(5, 0)).toBe(0);
    expect(pct(1, -1)).toBe(0);
  });

  it("reaches 100 only when the part is the whole", () => {
    expect(pct(50, 50)).toBe(100);
    expect(pct(49, 50)).toBe(98);
  });
});

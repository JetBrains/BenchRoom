// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { BuildStatusBadge, RunStatusBadge } from "./Controls";

afterEach(cleanup);

describe("RunStatusBadge", () => {
  it("animates only a queued or running run", () => {
    const { container, rerender } = render(<RunStatusBadge status="RUNNING" />);
    expect(container.querySelector(".spin")).not.toBeNull();

    rerender(<RunStatusBadge status="QUEUED" />);
    expect(container.querySelector(".spin")).not.toBeNull();

    rerender(<RunStatusBadge status="STOPPED" />);
    expect(container.querySelector(".spin")).toBeNull();
  });

  it("says the status in words, not only in colour", () => {
    render(<RunStatusBadge status="FAILED" />);
    expect(screen.getByText("Failed").className).toContain("status-failed");
  });

  it("renders nothing for a server that sends no status", () => {
    const { container } = render(<RunStatusBadge status={undefined} />);
    expect(container.innerHTML).toBe("");
  });
});

describe("BuildStatusBadge", () => {
  it("shows a running build with the spinner", () => {
    const { container } = render(<BuildStatusBadge status="RUNNING" />);
    expect(screen.getByText("Running")).toBeTruthy();
    expect(container.querySelector(".spin")).not.toBeNull();
  });
});

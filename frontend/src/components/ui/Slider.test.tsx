// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Slider } from "./Controls";

afterEach(cleanup);

function slider() {
  return screen.getByRole("slider") as HTMLInputElement;
}

describe("Slider", () => {
  it("carries its bounds onto the input rather than only into the hint", () => {
    render(<Slider label="Parallel TeamCity builds" value={9} min={1} max={25} onChange={vi.fn()} />);
    expect(slider()).toMatchObject({ min: "1", max: "25", value: "9" });
  });

  it("reports whole numbers", () => {
    const onChange = vi.fn();
    render(<Slider label="Builds" value={9} min={1} max={25} onChange={onChange} />);
    fireEvent.change(slider(), { target: { value: "17" } });
    expect(onChange).toHaveBeenCalledWith(17);
  });

  // Dragging off the recommendation is easy; remembering what it was is not.
  it("puts the value back on the recommendation when its mark is clicked", () => {
    const onChange = vi.fn();
    render(<Slider label="Builds" value={20} min={1} max={25} recommended={9} onChange={onChange} />);
    fireEvent.click(screen.getByTitle("Recommended: 9"));
    expect(onChange).toHaveBeenCalledWith(9);
  });

  // A track whose thumb cannot move still renders it against the left end, which
  // reads as a control disagreeing with its own value.
  it("drops the track entirely when the bounds leave nothing to choose", () => {
    render(<Slider label="Builds" value={25} min={25} max={25} recommended={25} onChange={vi.fn()} />);
    expect(screen.queryByRole("slider")).toBeNull();
    expect(screen.queryByTitle("Recommended: 25")).toBeNull();
    expect(screen.getByText("25")).toBeTruthy();
  });

  it("shows where the track starts and ends", () => {
    render(<Slider label="Builds" value={9} min={1} max={25} onChange={vi.fn()} />);
    expect(screen.getByText("1")).toBeTruthy();
    expect(screen.getByText("25")).toBeTruthy();
  });
});

// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";
import { afterEach, describe, expect, it } from "vitest";
import { Dropdown } from "./Dropdown";

afterEach(cleanup);

function Harness() {
  const [open, setOpen] = useState(false);
  return (
    <div>
      <span>outside</span>
      <Dropdown label="New preset" open={open} onOpenChange={setOpen}>
        <button className="menu-item" onClick={() => setOpen(false)}>
          Standard
        </button>
      </Dropdown>
    </div>
  );
}

describe("Dropdown", () => {
  it("opens its menu from the button and closes it again", () => {
    render(<Harness />);
    expect(screen.queryByRole("menu")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: /New preset/ }));
    expect(screen.getByRole("menu")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /New preset/ }));
    expect(screen.queryByRole("menu")).toBeNull();
  });

  it("closes on a click outside", () => {
    render(<Harness />);
    fireEvent.click(screen.getByRole("button", { name: /New preset/ }));

    fireEvent.mouseDown(screen.getByText("outside"));

    expect(screen.queryByRole("menu")).toBeNull();
  });

  it("closes when an item acts", () => {
    render(<Harness />);
    fireEvent.click(screen.getByRole("button", { name: /New preset/ }));

    fireEvent.click(screen.getByText("Standard"));

    expect(screen.queryByRole("menu")).toBeNull();
  });
});

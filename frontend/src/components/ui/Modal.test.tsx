// @vitest-environment jsdom
import { cleanup, fireEvent, render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Modal } from "./Modal";

afterEach(cleanup);

describe("Escape", () => {
  it("closes a dialog", () => {
    const onClose = vi.fn();
    render(<Modal title="Only" onClose={onClose}>body</Modal>);

    fireEvent.keyDown(window, { key: "Escape" });

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("closes only the dialog opened on top of another one", () => {
    const outer = vi.fn();
    const inner = vi.fn();
    render(
      <Modal title="Outer" onClose={outer}>
        <Modal title="Inner" onClose={inner}>
          body
        </Modal>
      </Modal>,
    );

    fireEvent.keyDown(window, { key: "Escape" });

    expect(inner).toHaveBeenCalledTimes(1);
    expect(outer).not.toHaveBeenCalled();
  });

  it("closes the outer dialog again once the inner one is gone", () => {
    const outer = vi.fn();
    const { rerender } = render(
      <Modal title="Outer" onClose={outer}>
        <Modal title="Inner" onClose={vi.fn()}>
          body
        </Modal>
      </Modal>,
    );
    rerender(<Modal title="Outer" onClose={outer}>body</Modal>);

    fireEvent.keyDown(window, { key: "Escape" });

    expect(outer).toHaveBeenCalledTimes(1);
  });
});

describe("a click on the backdrop", () => {
  it("of a dialog opened on top of another one closes only that one", () => {
    const outer = vi.fn();
    const inner = vi.fn();
    const { container } = render(
      <Modal title="Outer" onClose={outer}>
        <Modal title="Inner" onClose={inner}>
          body
        </Modal>
      </Modal>,
    );

    fireEvent.mouseDown(container.querySelectorAll(".overlay")[1]);

    expect(inner).toHaveBeenCalledTimes(1);
    expect(outer).not.toHaveBeenCalled();
  });
});

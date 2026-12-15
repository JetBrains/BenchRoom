// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { BLANK_VALUE_MESSAGE, EditableText } from "./EditableText";

interface Deferred {
  promise: Promise<void>;
  resolve: () => void;
  reject: (reason: unknown) => void;
}

function deferred(): Deferred {
  let resolve!: () => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<void>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

afterEach(cleanup);

function show({
  value = "nightly-kotlin",
  onSave = vi.fn(() => Promise.resolve()),
  onError = vi.fn(),
}: {
  value?: string;
  onSave?: (next: string) => Promise<unknown>;
  onError?: (err: unknown) => void;
} = {}) {
  const view = render(<EditableText value={value} onSave={onSave} onError={onError} label="Rename dataset" />);
  return { ...view, onSave, onError };
}

function typeAndPress(text: string, key: string) {
  fireEvent.click(screen.getByRole("button", { name: "Rename dataset" }));
  const input = screen.getByRole("textbox", { name: "Rename dataset" });
  fireEvent.change(input, { target: { value: text } });
  fireEvent.keyDown(input, { key });
}

describe("EditableText", () => {
  it("opens the field prefilled with the current value", () => {
    show();
    fireEvent.click(screen.getByRole("button", { name: "Rename dataset" }));
    expect((screen.getByRole("textbox", { name: "Rename dataset" }) as HTMLInputElement).value).toBe("nightly-kotlin");
  });

  it("saves on Enter and shows the new value while the save is in flight", async () => {
    const save = deferred();
    const { onSave } = show({ onSave: vi.fn(() => save.promise) });

    typeAndPress("nightly-python", "Enter");

    expect(onSave).toHaveBeenCalledWith("nightly-python");
    expect(screen.getByText("nightly-python")).toBeTruthy();
    await act(async () => save.resolve());
    expect(screen.getByText("nightly-python")).toBeTruthy();
    expect(screen.queryByRole("textbox")).toBeNull();
  });

  it("reverts to the previous value and reports the error when the save fails", async () => {
    const save = deferred();
    const { onError } = show({ onSave: () => save.promise });

    typeAndPress("nightly-python", "Enter");
    await act(async () => save.reject(new Error("Collection with tag 'nightly-python' already exists")));

    expect(screen.getByText("nightly-kotlin")).toBeTruthy();
    expect(screen.queryByText("nightly-python")).toBeNull();
    expect(onError).toHaveBeenCalledWith(new Error("Collection with tag 'nightly-python' already exists"));
  });

  // The caller refetches after a save; once that lands, the source is the truth again.
  it("follows the source value once it changes after a save", async () => {
    const { rerender, onSave, onError } = show();
    typeAndPress("nightly-python", "Enter");
    await act(async () => {});

    rerender(<EditableText value="renamed-elsewhere" onSave={onSave} onError={onError} label="Rename dataset" />);

    expect(screen.getByText("renamed-elsewhere")).toBeTruthy();
  });

  it("cancels on Escape without saving", () => {
    const { onSave } = show();
    typeAndPress("nightly-python", "Escape");

    expect(onSave).not.toHaveBeenCalled();
    expect(screen.getByText("nightly-kotlin")).toBeTruthy();
  });

  it("cancels when the field loses focus", () => {
    const { onSave } = show();
    fireEvent.click(screen.getByRole("button", { name: "Rename dataset" }));
    const input = screen.getByRole("textbox", { name: "Rename dataset" });
    fireEvent.change(input, { target: { value: "nightly-python" } });
    fireEvent.blur(input);

    expect(onSave).not.toHaveBeenCalled();
    expect(screen.getByText("nightly-kotlin")).toBeTruthy();
  });

  it("does not save an unchanged value", () => {
    const { onSave, onError } = show();
    typeAndPress("nightly-kotlin", "Enter");

    expect(onSave).not.toHaveBeenCalled();
    expect(onError).not.toHaveBeenCalled();
    expect(screen.getByText("nightly-kotlin")).toBeTruthy();
  });

  it.each(["", "  "])("reports the blank value %j as an error instead of saving it", (blank) => {
    const { onSave, onError } = show();
    typeAndPress(blank, "Enter");

    expect(onSave).not.toHaveBeenCalled();
    expect(onError).toHaveBeenCalledWith(new Error(BLANK_VALUE_MESSAGE));
    expect(screen.getByText("nightly-kotlin")).toBeTruthy();
  });

  it("does not pass clicks on to the row it sits in", () => {
    const onRowClick = vi.fn();
    render(
      <div onClick={onRowClick}>
        <EditableText value="nightly-kotlin" onSave={() => Promise.resolve()} label="Rename dataset" />
      </div>,
    );

    fireEvent.click(screen.getByRole("button", { name: "Rename dataset" }));
    fireEvent.click(screen.getByRole("textbox", { name: "Rename dataset" }));

    expect(onRowClick).not.toHaveBeenCalled();
  });
});

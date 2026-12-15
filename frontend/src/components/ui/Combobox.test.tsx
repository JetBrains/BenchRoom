// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { Combobox, SearchSelect, TokenInput } from "./Combobox";

const CHOICES = [
  { id: "col-a", label: "nightly-kotlin" },
  { id: "col-b", label: "f2d82517-46ee-426b-96d0-a75d210cb9e1" },
  { id: "col-c", label: "nightly-python" },
];

afterEach(cleanup);

function open(onChange = vi.fn(), value = "") {
  render(<SearchSelect value={value} choices={CHOICES} onChange={onChange} />);
  const input = screen.getByRole("combobox") as HTMLInputElement;
  fireEvent.focus(input);
  return { input, onChange };
}

describe("SearchSelect", () => {
  it("shows the chosen option's label, not its id", () => {
    render(<SearchSelect value="col-b" choices={CHOICES} onChange={vi.fn()} />);
    expect((screen.getByRole("combobox") as HTMLInputElement).value).toBe("f2d82517-46ee-426b-96d0-a75d210cb9e1");
  });

  it("narrows the list as you type", () => {
    const { input } = open();
    expect(screen.getAllByRole("option")).toHaveLength(3);

    fireEvent.change(input, { target: { value: "python" } });
    expect(screen.getAllByRole("option").map((o) => o.textContent)).toEqual(["nightly-python"]);
  });

  // Typing part of a UUID is the whole point: the ids are unreadable and nobody
  // is going to scroll a list of them looking for the right one.
  it("matches on any part of the label", () => {
    const { input } = open();
    fireEvent.change(input, { target: { value: "426b" } });
    expect(screen.getAllByRole("option").map((o) => o.textContent)).toEqual([
      "f2d82517-46ee-426b-96d0-a75d210cb9e1",
    ]);
  });

  it("commits the option that was clicked", () => {
    const { input, onChange } = open();
    fireEvent.change(input, { target: { value: "kotlin" } });
    fireEvent.mouseDown(screen.getByText("nightly-kotlin"));
    expect(onChange).toHaveBeenCalledWith("col-a");
  });

  it("commits on Enter once the query leaves one option standing", () => {
    const { input, onChange } = open();
    fireEvent.change(input, { target: { value: "kotlin" } });
    fireEvent.keyDown(input, { key: "Enter" });
    expect(onChange).toHaveBeenCalledWith("col-a");
  });

  // The reason this isn't a plain text field: a validation run can only name a
  // dataset that exists, so a typo must never become the value.
  it("never commits typed text that matches nothing", () => {
    const { input, onChange } = open();
    fireEvent.change(input, { target: { value: "not-a-dataset" } });
    expect(screen.queryAllByRole("option")).toHaveLength(0);
    expect(screen.getByText("Nothing matches")).toBeTruthy();

    fireEvent.keyDown(input, { key: "Enter" });
    expect(onChange).not.toHaveBeenCalled();
  });

  // The menu lives inside the element it is measured against, so a menu still in
  // normal flow at measuring time adds its own height to that element's box and
  // the menu lands a menu's height below the field. jsdom does no layout, so what
  // is checked is the precondition: by the time the field is measured, the menu
  // must already be out of flow.
  it("is out of flow before the field it anchors to is measured", () => {
    let menuAtMeasure: string | undefined;
    const rect = { x: 0, y: 0, top: 0, left: 0, right: 0, bottom: 0, width: 0, height: 0, toJSON: () => ({}) };
    const spy = vi.spyOn(Element.prototype, "getBoundingClientRect").mockImplementation(function (this: Element) {
      if (this.classList.contains("combo")) {
        menuAtMeasure = this.querySelector<HTMLElement>('[role="listbox"]')?.style.position ?? "no menu rendered";
      }
      return rect as DOMRect;
    });

    open();

    expect(menuAtMeasure).toBe("fixed");
    spy.mockRestore();
  });

  it("puts the previous choice back when a search is abandoned", () => {
    const onChange = vi.fn();
    const { input } = open(onChange, "col-a");
    fireEvent.change(input, { target: { value: "zzz" } });
    fireEvent.keyDown(input, { key: "Escape" });

    expect(input.value).toBe("nightly-kotlin");
    expect(onChange).not.toHaveBeenCalled();
  });
});

// The two dependency lists sit next to each other in the filter editor, so a menu left open by
// a field that no longer has focus is drawn over its neighbour's.
describe("TokenInput menu dismissal", () => {
  const OPTS = ["org.springframework.boot:spring-boot", "io.ktor:ktor-server-core"];

  // act() around focus(), not fireEvent.focus: only the real call emits the focusin that bubbles
  // to the document, and only act() flushes the state update it triggers.
  const focus = (el: HTMLElement) => act(() => el.focus());

  function fields() {
    render(
      <>
        <TokenInput values={[]} options={OPTS} onChange={vi.fn()} placeholder="all of" />
        <TokenInput values={[]} options={OPTS} onChange={vi.fn()} placeholder="at least one of" />
        <button type="button">elsewhere</button>
      </>,
    );
    const [first, second] = screen.getAllByRole("combobox") as HTMLInputElement[];
    return { first, second, outside: screen.getByRole("button", { name: "elsewhere" }) };
  }

  it("keeps only the focused field's menu open when focus moves to the next one", () => {
    const { first, second } = fields();

    focus(first);
    expect(screen.getAllByRole("listbox")).toHaveLength(1);

    focus(second);
    const menus = screen.getAllByRole("listbox");
    expect(menus).toHaveLength(1);
    expect(menus[0].id).toBe(second.getAttribute("aria-controls"));
  });

  it("closes the menu when focus leaves for something that is not a suggestion field", () => {
    const { first, outside } = fields();
    focus(first);
    focus(outside);
    expect(screen.queryAllByRole("listbox")).toHaveLength(0);
  });

  // Focus landing on <body> is what grabbing the menu's own scrollbar looks like; dismissing on
  // that would close the menu the user is trying to scroll.
  it("stays open when focus falls through to the document body", () => {
    const { first } = fields();
    focus(first);
    focus(document.body);
    expect(screen.getAllByRole("listbox")).toHaveLength(1);
  });
});

describe("Combobox commit", () => {
  function showCombobox() {
    const onCommit = vi.fn();
    render(<Combobox value="C" options={["C", "C++", "Clojure"]} onChange={() => {}} onCommit={onCommit} />);
    const input = screen.getByRole("combobox");
    fireEvent.focus(input);
    return { input, onCommit };
  }

  it("does not commit while typing", () => {
    const { input, onCommit } = showCombobox();
    fireEvent.change(input, { target: { value: "Cl" } });
    expect(onCommit).not.toHaveBeenCalled();
  });

  it("commits when an option is picked", () => {
    const { onCommit } = showCombobox();
    fireEvent.mouseDown(screen.getByText("Clojure"));
    expect(onCommit).toHaveBeenCalledOnce();
  });

  it("commits on Enter", () => {
    const { input, onCommit } = showCombobox();
    fireEvent.keyDown(input, { key: "Enter" });
    expect(onCommit).toHaveBeenCalledOnce();
  });

  it("commits when the field is left", () => {
    const { input, onCommit } = showCombobox();
    fireEvent.blur(input);
    expect(onCommit).toHaveBeenCalledOnce();
  });
});

describe("Combobox exact match", () => {
  // jsdom does no layout and lacks scrollIntoView, which the menu calls on its highlighted row.
  beforeAll(() => {
    Element.prototype.scrollIntoView ??= () => {};
  });

  // Controlled like every real use, so typing updates the value the list is narrowed by.
  function Typed({ onCommit, onPick, choices }: { onCommit?: () => void; onPick?: () => void; choices?: { id: string; label: string }[] }) {
    const [value, setValue] = useState("");
    return (
      <>
        <Combobox
          value={value}
          options={choices ? undefined : ["Java", "JavaScript", "Kotlin"]}
          choices={choices}
          onChange={setValue}
          onPick={onPick}
          onCommit={onCommit}
        />
        <output>{value}</output>
      </>
    );
  }

  function type(text: string, props: Parameters<typeof Typed>[0] = {}) {
    render(<Typed {...props} />);
    const input = screen.getByRole("combobox") as HTMLInputElement;
    fireEvent.focus(input);
    for (let i = 1; i <= text.length; i++) fireEvent.change(input, { target: { value: text.slice(0, i) } });
    return input;
  }

  const highlighted = () => screen.getAllByRole("option").filter((o) => o.getAttribute("aria-selected") === "true").map((o) => o.textContent);

  it("keeps the option typed in full, ahead of the longer ones and highlighted", () => {
    type("Java");
    expect(screen.getAllByRole("option").map((o) => o.textContent)).toEqual(["Java", "JavaScript"]);
    expect(highlighted()).toEqual(["Java"]);
  });

  it("takes the exact option on Enter, in its own spelling", () => {
    const onCommit = vi.fn();
    const input = type("java", { onCommit });
    fireEvent.keyDown(input, { key: "Enter" });
    expect(document.querySelector("output")?.textContent).toBe("Java");
    expect(onCommit).toHaveBeenCalledOnce();
    expect(screen.queryByRole("listbox")).toBeNull();
  });

  it("highlights nothing while the text is only a prefix", () => {
    type("Jav");
    expect(highlighted()).toEqual([]);
  });

  // Picking a dataset row is not the same as typing its name: the row may be someone else's.
  it("leaves a choice with the typed label unpicked on Enter", () => {
    const onPick = vi.fn();
    const input = type("nightly-kotlin", { onPick, choices: CHOICES });
    expect(highlighted()).toEqual([]);
    fireEvent.keyDown(input, { key: "Enter" });
    expect(onPick).not.toHaveBeenCalled();
    expect(document.querySelector("output")?.textContent).toBe("nightly-kotlin");
  });
});

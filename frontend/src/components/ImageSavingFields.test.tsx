// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { REGISTRY_TARGETS, type ValidationForm } from "../lib/config";
import { sampleForm } from "../test/sampleForm";
import { ImageSavingFields } from "./ImageSavingFields";

function show(patch: Partial<ValidationForm> = {}, onChange: (patch: Partial<ValidationForm>) => void = () => {}) {
  render(<ImageSavingFields validation={{ ...sampleForm().validation, ...patch }} onChange={onChange} />);
}

function Editable({ initial = {} }: { initial?: Partial<ValidationForm> }) {
  const [validation, setValidation] = useState({ ...sampleForm().validation, ...initial });
  return <ImageSavingFields validation={validation} onChange={(patch) => setValidation((v) => ({ ...v, ...patch }))} />;
}

const picked = (label: string) => screen.getByRole("button", { name: label }).className.includes("on");

afterEach(cleanup);

describe("ImageSavingFields", () => {
  it("shows where images are pushed while pushing is on", () => {
    show();
    expect(screen.getByDisplayValue("your-project/validation-images")).toBeTruthy();
    expect(screen.getByText("example.invalid/your-project/validation-images")).toBeTruthy();
  });

  it("hides the registry fields while pushing is off", () => {
    show({ push_images: false });
    expect(screen.queryByText("Path")).toBeNull();
  });

  it("flips push_images when the switch is clicked", () => {
    const onChange = vi.fn();
    show({}, onChange);
    fireEvent.click(screen.getByRole("switch"));
    expect(onChange).toHaveBeenCalledWith({ push_images: false });
  });

  it("builds the repository from the registry and the path", () => {
    show({ image_registry: "reg.example/", image_path: "/team/images" });
    expect(screen.getByText("reg.example/team/images")).toBeTruthy();
  });

  it("fills in the GAR registry when GAR is chosen", () => {
    const onChange = vi.fn();
    show({}, onChange);
    fireEvent.click(screen.getByRole("button", { name: "GAR" }));
    expect(onChange).toHaveBeenCalledWith({
      image_credentials: "GAR",
      image_registry: "example.invalid",
      image_path: "your-project/validation-images",
    });
  });

  it("offers GAR and Custom targets", () => {
    show();
    expect(picked("GAR")).toBe(true);
    expect(picked("Custom")).toBe(false);
  });

  it("shows fields that do not match GAR as custom", () => {
    show({ image_path: "p/other/containers" });
    expect(picked("Custom")).toBe(true);
  });

  it("keeps the values when Custom is chosen", () => {
    const onChange = vi.fn();
    show({}, onChange);
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    expect(picked("Custom")).toBe(true);
    expect(onChange).not.toHaveBeenCalled();
  });

  it("stays on Custom once a field is edited, even when changed back to GAR values", () => {
    render(<Editable />);
    fireEvent.change(screen.getByDisplayValue("example.invalid"), { target: { value: "reg.example" } });
    expect(picked("Custom")).toBe(true);
    fireEvent.change(screen.getByDisplayValue("reg.example"), { target: { value: "example.invalid" } });
    expect(picked("Custom")).toBe(true);
  });

  it("leaves the target alone when only the image tag is edited", () => {
    render(<Editable />);
    fireEvent.change(screen.getByDisplayValue("latest"), { target: { value: "v2" } });
    expect(picked("GAR")).toBe(true);
  });

  it("shows what a replaced form matches after Custom was chosen, as when another preset is loaded", () => {
    const initial = { ...sampleForm().validation, image_path: "other-project/images" };
    const { rerender } = render(<ImageSavingFields validation={initial} onChange={() => {}} />);
    fireEvent.click(screen.getByRole("button", { name: "Custom" }));
    rerender(<ImageSavingFields validation={{ ...sampleForm().validation, ...REGISTRY_TARGETS.GAR }} onChange={() => {}} />);
    expect(picked("GAR")).toBe(true);
  });

  it("fills in GAR again when GAR is chosen after Custom", () => {
    render(<Editable initial={{ image_path: "p/other/containers" }} />);
    fireEvent.click(screen.getByRole("button", { name: "GAR" }));
    expect(picked("GAR")).toBe(true);
    expect(screen.getByDisplayValue("your-project/validation-images")).toBeTruthy();
  });
});

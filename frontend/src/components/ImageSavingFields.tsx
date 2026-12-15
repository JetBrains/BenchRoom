import { useState } from "react";
import {
  REGISTRY_CREDENTIALS,
  REGISTRY_TARGETS,
  registryTargetOf,
  repositoryOf,
  type RegistryTarget,
  type ValidationForm,
} from "../lib/config";
import { Field, Segmented, type SegOption, Toggle } from "./ui/Controls";

const TARGET_OPTIONS: SegOption<RegistryTarget>[] = [
  { value: "GAR", label: "GAR" },
  { value: "CUSTOM", label: "Custom" },
];

const targetFields = (v: ValidationForm) => JSON.stringify([v.image_credentials, v.image_registry, v.image_path]);

export function ImageSavingFields({
  validation,
  onChange,
}: {
  validation: ValidationForm;
  onChange: (patch: Partial<ValidationForm>) => void;
}) {
  const togglePush = () => onChange({ push_images: !validation.push_images });
  // Custom stays picked for the fields it was chosen or edited with. Loading another preset shows its configured target.
  const [customFields, setCustomFields] = useState<string | null>(null);
  const target = customFields === targetFields(validation) ? "CUSTOM" : registryTargetOf(validation);
  const pickTarget = (v: RegistryTarget) => {
    if (v === "CUSTOM") {
      setCustomFields(targetFields(validation));
    } else {
      setCustomFields(null);
      onChange(REGISTRY_TARGETS[v]);
    }
  };
  const editTarget = (patch: Partial<ValidationForm>) => {
    setCustomFields(targetFields({ ...validation, ...patch }));
    onChange(patch);
  };
  return (
    <>
      <label className="toggle-line" onClick={togglePush}>
        <Toggle on={validation.push_images} onChange={togglePush} />
        <span>Push validated images to the registry</span>
      </label>
      {validation.push_images && (
        <>
          <Field label="Push to">
            <Segmented<RegistryTarget> options={TARGET_OPTIONS} value={target} onChange={pickTarget} />
          </Field>
          <div className="field-grid">
            <Field label="Credentials" style={{ maxWidth: 160 }}>
              <select
                className="select"
                value={validation.image_credentials}
                onChange={(e) => editTarget({ image_credentials: e.target.value as ValidationForm["image_credentials"] })}
              >
                {REGISTRY_CREDENTIALS.map((c) => (
                  <option key={c} value={c}>
                    {c}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Registry" style={{ maxWidth: 240 }}>
              <input className="input" value={validation.image_registry} onChange={(e) => editTarget({ image_registry: e.target.value })} />
            </Field>
            <Field label="Image tag" style={{ maxWidth: 160 }}>
              <input className="input" value={validation.image_tag} onChange={(e) => onChange({ image_tag: e.target.value })} />
            </Field>
          </div>
          <Field
            label="Path"
            hint={
              <>
                Pushes to <span className="mono">{repositoryOf(validation)}</span>
              </>
            }
          >
            <input className="input" value={validation.image_path} onChange={(e) => editTarget({ image_path: e.target.value })} />
          </Field>
        </>
      )}
    </>
  );
}

import { useEffect, useMemo, useState } from "react";
import { api } from "../api/client";
import { DEFAULT_PRESET_NAME, type Preset, type BuiltInPreset } from "../api/types";
import { useApp } from "../app/context";
import { TokenInput } from "../components/ui/Combobox";
import { Field, NumberField, Toggle } from "../components/ui/Controls";
import { BackIcon, CheckIcon } from "../components/ui/Icons";
import { FilterList, LanguageReviewNote } from "../components/ui/FilterList";
import { ImageSavingFields } from "../components/ImageSavingFields";
import { useAsync } from "../hooks/useAsync";
import {
  BUILD_PLATFORMS,
  CLONE_METHODS,
  COMMIT_FILTERS,
  filterConfigError,
  formLanguage,
  languageReview,
  ISSUE_SYSTEMS,
  MOUNT_CATALOG,
  PIPELINE_QUALITY_CHECKS,
  PR_FILTERS,
  REPO_FILTERS,
  VALIDATION_STRATEGIES,
  VCS_IDS,
  buildForm,
  buildPayload,
  isVolumeMount,
  CUTOFF_LABEL,
  type ConfigForm,
  withFilterPatch,
  type FilterState,
  withFilterCommit,
  withLanguageSuggestions,
} from "../lib/config";
import { LIMITS } from "../lib/limits";
import { navigate } from "../lib/router";
import {
  DEFAULT_RUN_DEFAULTS,
  getPresetTags,
  getRunDefaults,
  setPresetTags,
  setRunDefaults,
  usePresetTags,
  type RunDefaults,
} from "../lib/settings";

type Section = "repo_search" | "pr_search" | "commit_search";

function Card({ title, desc, children }: { title: string; desc?: string; children: React.ReactNode }) {
  return (
    <div className="editor-card">
      <div>
        <h3 className="h3">{title}</h3>
        {desc && <div className="section-desc">{desc}</div>}
      </div>
      {children}
    </div>
  );
}

function Sel<T extends string>({
  label,
  value,
  options,
  onChange,
  width,
}: {
  label: string;
  value: T;
  options: readonly T[];
  onChange: (v: T) => void;
  width?: number;
}) {
  return (
    <Field label={label} style={{ maxWidth: width ?? 200 }}>
      <select className="select" value={value} onChange={(e) => onChange(e.target.value as T)}>
        {options.map((o) => (
          <option key={o} value={o}>
            {o === "" ? "Auto" : o}
          </option>
        ))}
      </select>
    </Field>
  );
}

export function PresetEditor({ id, builtIn }: { id?: string; builtIn?: string }) {
  const { toast } = useApp();
  const { data: presets, error: presetsError } = useAsync(() => api.listPresets(), []);
  const { data: builtIns, error: builtInsError } = useAsync(
    () => (builtIn ? api.listBuiltInPresets() : Promise.resolve([])),
    [builtIn],
  );
  const [form, setForm] = useState<ConfigForm | null>(null);
  const [tags, setTags] = useState<string[]>([]);
  const allPresetTags = usePresetTags();
  const knownTags = useMemo(() => [...new Set(Object.values(allPresetTags).flat())].sort(), [allPresetTags]);
  const [runDefaults, setLocalRunDefaults] = useState<RunDefaults>(DEFAULT_RUN_DEFAULTS);
  const [adv, setAdv] = useState<Record<string, boolean>>({});
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const existing: Preset | undefined = useMemo(
    () => (id ? presets?.find((p) => p.id === id) : undefined),
    [presets, id],
  );
  const template: BuiltInPreset | undefined = useMemo(
    () => (builtIn ? builtIns?.find((p) => p.name === builtIn) : undefined),
    [builtIns, builtIn],
  );

  // Initialise the form once the preset list has loaded (edit needs the target
  // preset; create seeds from the built-in preset it was started from).
  useEffect(() => {
    if (form) return;
    if (id) {
      if (!presets) return;
      if (!existing) return;
      setForm(buildForm(existing));
      setTags(getPresetTags(existing.id));
      setLocalRunDefaults(getRunDefaults(existing.id));
    } else if (builtIn) {
      if (!template) return;
      // Left for the user to name: every preset made from it would otherwise carry the built-in preset's name.
      setForm({ ...buildForm(template), name: "" });
    }
  }, [presets, existing, id, builtIn, template, form]);

  if (presetsError && !form) return <div className="placeholder error">Failed to load presets: {presetsError}</div>;
  if (id && presets && !existing) return <div className="placeholder error">Preset not found.</div>;
  if (builtInsError && !form) return <div className="placeholder error">Failed to load the built-in presets: {builtInsError}</div>;
  if (builtIn && builtIns && !template) return <div className="placeholder error">Built-in preset not found.</div>;
  if (!form) return <div className="placeholder">Loading preset…</div>;

  const basePresets = (presets ?? []).filter((p) => p.id !== id);
  const isPr = form.main.code_change_type === "PR";
  const changeSection: Section = isPr ? "pr_search" : "commit_search";
  const language = formLanguage(form);

  const patchMain = (patch: Partial<ConfigForm["main"]>) => setForm((f) => (f ? { ...f, main: { ...f.main, ...patch } } : f));
  const patchVal = (patch: Partial<ConfigForm["validation"]>) => setForm((f) => (f ? { ...f, validation: { ...f.validation, ...patch } } : f));
  const patchDocker = (patch: Partial<ConfigForm["docker"]>) => setForm((f) => (f ? { ...f, docker: { ...f.docker, ...patch } } : f));
  const patchFilter = (section: Section, field: string, patch: Partial<FilterState>) =>
    setForm((f) => (f ? withFilterPatch(f, section, field, patch) : f));
  const commitFilter = (section: Section, field: string) => setForm((f) => (f ? withFilterCommit(f, section, field) : f));
  const languageNote = (
    <LanguageReviewNote review={languageReview(form)} onUseSuggestions={() => setForm((f) => (f ? withLanguageSuggestions(f) : f))} />
  );

  const addMount = (v: string) => {
    const m = MOUNT_CATALOG.find((c) => c.v === v);
    if (!m) return;
    patchDocker({
      mounts: [...form.docker.mounts, { machine_path: m.machine_path, container_path: m.container_path, create_if_not_exists: true }],
    });
  };
  const availableMounts = MOUNT_CATALOG.filter((m) => !form.docker.mounts.some((row) => row.container_path === m.container_path));

  async function save() {
    if (!form) return;
    if (!form.name.trim()) {
      setError("Name is required.");
      return;
    }
    const emptyFilters = filterConfigError(form);
    if (emptyFilters) {
      setError(emptyFilters);
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const payload = buildPayload(form);
      const saved = id && existing ? await api.updatePreset(existing.id, payload) : await api.createPreset(payload);
      setPresetTags(saved.id, tags);
      setRunDefaults(saved.id, runDefaults);
      toast(id ? "Preset saved" : `Preset "${saved.name}" created`);
      navigate({ name: "presets" });
    } catch (e) {
      setError(e instanceof Error ? e.message : "Could not save preset");
    } finally {
      setSaving(false);
    }
  }

  // Copying is one-shot: presets carry no link to what they were based on, so the
  // name is the only field kept — everything else comes from the base.
  function applyBase(baseId: string) {
    const base = presets?.find((p) => p.id === baseId);
    if (!base) return;
    const confirmed = window.confirm(
      `Replace the settings in this editor with those from "${base.name}"? Only the name is kept, and nothing is saved until you press Save.`,
    );
    if (!confirmed) return;
    setForm((f) => ({ ...buildForm(base), name: f?.name ?? "" }));
    setTags(getPresetTags(base.id));
    setLocalRunDefaults(getRunDefaults(base.id));
    setError(null);
    toast(`Settings copied from "${base.name}"`);
  }

  async function saveAsNew() {
    if (!form) return;
    const emptyFilters = filterConfigError(form);
    if (emptyFilters) {
      setError(emptyFilters);
      return;
    }
    const name = window.prompt("Name for the new preset", `${form.name.trim() || "preset"}-copy`)?.trim();
    if (!name) return;
    setSaving(true);
    setError(null);
    try {
      const saved = await api.createPreset(buildPayload({ ...form, name }));
      setPresetTags(saved.id, tags);
      setRunDefaults(saved.id, runDefaults);
      toast(`Preset "${saved.name}" created`);
      navigate({ name: "presetEdit", id: saved.id });
    } catch (e) {
      setError(e instanceof Error ? e.message : "Could not save preset");
    } finally {
      setSaving(false);
    }
  }

  async function remove() {
    if (!existing) return;
    if (!window.confirm(`Delete preset "${existing.name}"? Runs keep their own config snapshots.`)) return;
    try {
      await api.deletePreset(existing.id);
      toast("Preset deleted");
      navigate({ name: "presets" });
    } catch (e) {
      toast(e instanceof Error ? e.message : "Could not delete preset", "error");
    }
  }

  return (
    <>
      <a className="back-link" onClick={() => navigate({ name: "presets" })}>
        <BackIcon /> All presets
      </a>
      <div className="row" style={{ gap: 12, marginBottom: 20 }}>
        <h1 className="h1 grow ellipsis" title={form.name || existing?.name}>
          {form.name || (id ? existing?.name : builtIn === DEFAULT_PRESET_NAME ? "New preset" : `New ${builtIn} preset`)}
        </h1>
        {id && (
          <button className="btn btn-danger" onClick={remove}>
            Delete
          </button>
        )}
        <button className="btn" onClick={() => navigate({ name: "presets" })}>
          Cancel
        </button>
        {id && (
          <button className="btn" disabled={saving} onClick={saveAsNew} title="Create a separate preset from these settings, leaving this one untouched">
            Save as new…
          </button>
        )}
        <button className="btn btn-primary" disabled={saving} onClick={save}>
          {saving ? "Saving…" : "Save preset"}
        </button>
      </div>

      <div className="col" style={{ maxWidth: 820, gap: 16 }}>
        {error && <div className="form-error">{error}</div>}

        <Card title="General" desc="A preset is a saved set of run settings. Starting a run from it fills the new-run dialog, where every value stays editable — the run keeps its own copy.">
          <div className="field-grid">
            <Field label="Name" required style={{ maxWidth: 260 }}>
              <input
                className="input"
                value={form.name}
                onChange={(e) => setForm((f) => (f ? { ...f, name: e.target.value } : f))}
              />
            </Field>
            <Field label="Description" style={{ flex: 1, minWidth: 240 }}>
              <input className="input" value={form.description} onChange={(e) => setForm((f) => (f ? { ...f, description: e.target.value } : f))} />
            </Field>
          </div>
          {basePresets.length > 0 && (
            <Field
              label="Base preset"
              hint="Fills every setting below from another preset, keeping the name. A one-time copy — the two presets stay independent."
              style={{ maxWidth: 260 }}
            >
              <select className="select" value="" onChange={(e) => e.target.value && applyBase(e.target.value)}>
                <option value="">{id ? "Copy settings from…" : "Start from…"}</option>
                {basePresets.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name}
                  </option>
                ))}
              </select>
            </Field>
          )}
          <Field label="Tags" hint="Labels to group and find presets in a long list. Kept in this browser, so teammates don’t see them.">
            <TokenInput values={tags} options={knownTags} placeholder="Add tag…" width={140} onChange={setTags} />
          </Field>
        </Card>

        <Card title="Environment" desc="Where repositories and issues are read from.">
          <div className="field-grid">
            <Sel label="VCS" value={form.main.vcs} options={VCS_IDS} onChange={(v) => patchMain({ vcs: v })} width={160} />
            <Sel label="Issue system" value={form.main.issue_system} options={ISSUE_SYSTEMS} onChange={(v) => patchMain({ issue_system: v })} width={180} />
            {form.main.issue_system === "JIRA" && (
              <Field label="Jira URL" style={{ maxWidth: 280 }}>
                <input className="input" value={form.main.jira_url} onChange={(e) => patchMain({ jira_url: e.target.value })} />
              </Field>
            )}
            {form.main.issue_system === "YOUTRACK" && (
              <Field label="YouTrack instance URL" required style={{ maxWidth: 320 }}>
                <input className="input" value={form.main.youtrack_url} onChange={(e) => patchMain({ youtrack_url: e.target.value })} placeholder="https://youtrack.example" />
              </Field>
            )}
          </div>
          <div className="banner banner-success" style={{ margin: 0 }}>
            <CheckIcon color="var(--green)" />
            <span>
              Credentials are never stored in a preset — each run uses the tokens from your{" "}
              <a onClick={() => navigate({ name: "settings" })}>Settings</a>.
            </span>
          </div>
        </Card>

        <Card title="Main" desc="Defaults for runs started from this preset.">
          <div className="field-grid">
            <Sel label="Code change type" value={form.main.code_change_type} options={["PR", "COMMIT"] as const} onChange={(v) => patchMain({ code_change_type: v })} width={180} />
            <NumberField label="Max tasks to find" value={runDefaults.maxTasksToFind} onChange={(v) => setLocalRunDefaults((d) => ({ ...d, maxTasksToFind: v }))} hint="Launch default" {...LIMITS.maxTasksToFind} />
            <NumberField label={`${CUTOFF_LABEL} (months)`} value={form.main.code_change_cutoff_months} onChange={(v) => patchMain({ code_change_cutoff_months: v })} width={180} {...LIMITS.codeChangeCutoffMonths} />
          </div>
        </Card>

        <Card title="Repository filters" desc="Used when a run searches for repositories instead of naming them. Disabled filters are skipped.">
          <FilterList
            defs={REPO_FILTERS}
            vcs={form.main.vcs}
            language={language}
            map={form.repo_search}
            notes={{ language_filter: languageNote }}
            onChange={(field, patch) => patchFilter("repo_search", field, patch)}
            onCommit={(field) => commitFilter("repo_search", field)}
            advancedOpen={!!adv.repo}
            onToggleAdvanced={() => setAdv((a) => ({ ...a, repo: !a.repo }))}
            note=""
          />
        </Card>

        <Card title={isPr ? "Pull request filters" : "Commit filters"} desc="Used when a run searches for changes instead of naming them.">
          <FilterList
            defs={isPr ? PR_FILTERS : COMMIT_FILTERS}
            vcs={form.main.vcs}
            language={language}
            map={form[changeSection]}
            onChange={(field, patch) => patchFilter(changeSection, field, patch)}
            advancedOpen={!!adv.change}
            onToggleAdvanced={() => setAdv((a) => ({ ...a, change: !a.change }))}
            note=""
          />
        </Card>

        <Card title="Quality and task generation" desc="Checks applied while a task is generated from a change.">
          <label className="toggle-line" onClick={() => setForm((f) => (f ? { ...f, fetch_version: !form.fetch_version } : f))}>
            <Toggle on={form.fetch_version} onChange={() => setForm((f) => (f ? { ...f, fetch_version: !form.fetch_version } : f))} />
            <span>Fetch project version for each task</span>
          </label>
          <div className="subpanel">
            <span className="subsection-label">Applied at the pipeline level</span>
            <span className="muted" style={{ fontSize: 12 }}>
              These generation checks always run in the collection pipeline:
            </span>
            {PIPELINE_QUALITY_CHECKS.map((c) => (
              <div key={c.label} className="row top" style={{ gap: 8 }}>
                <CheckIcon color="var(--green)" />
                <span style={{ fontSize: 13 }}>
                  <strong>{c.label}.</strong> <span className="muted">{c.desc}</span>
                </span>
              </div>
            ))}
          </div>
        </Card>

        <Card title="Validation" desc="Defaults for validation runs started from this preset.">
          <div className="field-grid">
            <NumberField label="Max tasks to validate" value={runDefaults.maxTasksToValidate ?? 0} onChange={(v) => setLocalRunDefaults((d) => ({ ...d, maxTasksToValidate: v < 1 ? null : v }))} hint="Launch default · 0 = all pending" width={190} {...LIMITS.maxTasksToValidate} />
            <Sel label="Validation strategy" value={form.validation.validation_strategy} options={VALIDATION_STRATEGIES} onChange={(v) => patchVal({ validation_strategy: v })} width={200} />
            <Sel label="Clone method" value={form.validation.clone_method} options={CLONE_METHODS} onChange={(v) => patchVal({ clone_method: v })} width={140} />
            <NumberField label="Docker repair attempts" value={form.validation.max_docker_repair_attempts} onChange={(v) => patchVal({ max_docker_repair_attempts: v })} width={180} {...LIMITS.maxDockerRepairAttempts} />
          </div>
          <div className="subpanel">
            <span className="subsection-label">Image saving</span>
            <ImageSavingFields validation={form.validation} onChange={patchVal} />
          </div>
        </Card>

        <Card title="Docker environment" desc="How the validation container is built.">
          <div className="field-grid">
            <Field label="Dockerfile directory" style={{ maxWidth: 200 }}>
              <input className="input" value={form.docker.dockerfile_directory} onChange={(e) => patchDocker({ dockerfile_directory: e.target.value })} />
            </Field>
            <Field label="Image tag" style={{ maxWidth: 260 }}>
              <input className="input" value={form.docker.docker_image_tag} onChange={(e) => patchDocker({ docker_image_tag: e.target.value })} />
            </Field>
            <Sel label="Build platform" value={form.docker.build_platform} options={BUILD_PLATFORMS} onChange={(v) => patchDocker({ build_platform: v })} width={160} />
          </div>
          <label className="toggle-line" onClick={() => patchDocker({ is_docker_in_docker: !form.docker.is_docker_in_docker })}>
            <Toggle on={form.docker.is_docker_in_docker} onChange={() => patchDocker({ is_docker_in_docker: !form.docker.is_docker_in_docker })} />
            <span>Docker in Docker</span>
            <span className="muted" style={{ fontSize: 12 }}>— required when the build itself starts containers</span>
          </label>
          <Field label="Mounts">
            <div className="card" style={{ background: "var(--panel)" }}>
              {form.docker.mounts.length === 0 && <div className="muted" style={{ padding: "8px 10px", fontSize: 12 }}>No cache mounts.</div>}
              {form.docker.mounts.map((m, i) => (
                <div key={`${m.container_path}-${i}`} className="mount-row">
                  <span className="ellipsis grow">{m.machine_path}</span>
                  {isVolumeMount(m) && <span className="muted" style={{ flex: "none", fontSize: 12 }}>volume</span>}
                  <span className="muted" style={{ flex: "none" }}>→</span>
                  <span className="ellipsis grow">{m.container_path}</span>
                  <button className="link-btn" style={{ color: "var(--text-muted)", flex: "none" }} onClick={() => patchDocker({ mounts: form.docker.mounts.filter((_, k) => k !== i) })}>
                    ✕
                  </button>
                </div>
              ))}
            </div>
          </Field>
          <select className="select" style={{ width: 280 }} value="" onChange={(e) => e.target.value && addMount(e.target.value)}>
            <option value="">Add cache mount…</option>
            {availableMounts.map((m) => (
              <option key={m.v} value={m.v}>
                {m.label}
              </option>
            ))}
          </select>
          <Field label="Post-clone script (optional)">
            <textarea className="textarea mono" value={form.docker.post_clone_script} placeholder="./gradlew --version" onChange={(e) => patchDocker({ post_clone_script: e.target.value })} />
          </Field>
          <Field label="Agent environment explanation">
            <textarea className="textarea" style={{ minHeight: 60 }} value={form.docker.agent_explanation} onChange={(e) => patchDocker({ agent_explanation: e.target.value })} />
          </Field>
        </Card>
      </div>
    </>
  );
}

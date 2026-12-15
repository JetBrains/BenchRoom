import { useApp } from "../../app/context";
import logoUrl from "../../assets/logo.svg";
import { navigate, pageToHash, type Page } from "../../lib/router";
import { toggleTheme, useTheme } from "../../lib/theme";
import { HelpIcon, MoonIcon, PlayIcon, SettingsIcon, SunIcon } from "../ui/Icons";

const TAB_GROUPS: Record<string, string> = {
  runs: "runs",
  run: "runs",
  presets: "presets",
  presetNew: "presets",
  presetEdit: "presets",
  datasets: "datasets",
  dataset: "datasets",
  settings: "",
};

export function Header({ page }: { page: Page }) {
  const { openLauncher, openHelp } = useApp();
  const theme = useTheme();
  const active = TAB_GROUPS[page.name] ?? "";

  const tab = (name: string, key: string, label: string) => (
    <button
      className={active === key ? "nav-tab active" : "nav-tab"}
      onClick={() => navigate({ name } as Page)}
    >
      {label}
    </button>
  );

  return (
    <div className="header">
      <a className="brand" href={pageToHash({ name: "runs" })}>
        <img src={logoUrl} alt="" width={28} height={28} />
        <span>Benchroom</span>
      </a>
      {tab("runs", "runs", "Runs")}
      {tab("presets", "presets", "Presets")}
      {tab("datasets", "datasets", "Datasets")}
      <div className="grow" />
      <div className="header-right">
        <button className="btn btn-primary btn-sm" onClick={() => openLauncher()}>
          <PlayIcon />
          New run
        </button>
        <button
          className="icon-btn"
          title={theme === "dark" ? "Switch to light theme" : "Switch to dark theme"}
          aria-label={theme === "dark" ? "Switch to light theme" : "Switch to dark theme"}
          aria-pressed={theme === "dark"}
          onClick={toggleTheme}
        >
          {theme === "dark" ? <SunIcon /> : <MoonIcon />}
        </button>
        <button className="icon-btn" title="Quick guide" onClick={openHelp}>
          <HelpIcon />
        </button>
        <button
          className={page.name === "settings" ? "icon-btn active" : "icon-btn"}
          title="Settings"
          aria-label="Settings"
          onClick={() => navigate({ name: "settings" })}
        >
          <SettingsIcon />
        </button>
      </div>
    </div>
  );
}

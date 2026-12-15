import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { AppProvider, type AppActions, type LauncherInit, type ToastAction, type ToastKind, type ToastMessage } from "./app/context";
import { NewRunDialog } from "./components/NewRunDialog";
import { QuickGuide } from "./components/QuickGuide";
import { ShareDialog } from "./components/ShareDialog";
import { Header } from "./components/shell/Header";
import { Toast } from "./components/ui/Toast";
import type { LaunchDraft } from "./lib/launch";
import { navigate, useRoute, type Page } from "./lib/router";
import { useGuide } from "./lib/settings";
import { Datasets } from "./pages/Datasets";
import { DatasetDetail } from "./pages/DatasetDetail";
import { PresetEditor } from "./pages/PresetEditor";
import { Presets } from "./pages/Presets";
import { RunDetail } from "./pages/RunDetail";
import { Runs } from "./pages/Runs";
import { Settings } from "./pages/Settings";

/** An open launcher: what it was opened for, plus a parked form to restore. */
interface LauncherState {
  init: LauncherInit;
  draft?: LaunchDraft;
}

function renderPage(page: Page) {
  switch (page.name) {
    case "runs":
      return <Runs />;
    case "run":
      return <RunDetail id={page.id} />;
    case "presets":
      return <Presets />;
    case "presetNew":
      return <PresetEditor key={`new-${page.builtIn}`} builtIn={page.builtIn} />;
    case "presetEdit":
      // Key by id so navigating between two preset URLs remounts with fresh state.
      return <PresetEditor key={page.id} id={page.id} />;
    case "datasets":
      return <Datasets />;
    case "dataset":
      return <DatasetDetail id={page.id} />;
    case "settings":
      return <Settings />;
  }
}

export function App() {
  const guide = useGuide();
  const page = useRoute();

  const [launcher, setLauncher] = useState<LauncherState | null>(null);
  // A form parked while the user is in Settings adding a token.
  const [pendingLaunch, setPendingLaunch] = useState<LaunchDraft | null>(null);
  const [share, setShare] = useState<string | null>(null);
  const [help, setHelp] = useState(false);
  const [toast, setToast] = useState<ToastMessage | null>(null);
  const toastTimer = useRef<number | undefined>(undefined);

  // Show the quick guide once, on the first visit. Hosted deployments provide
  // authentication outside this frontend; there is no in-app gate.
  useEffect(() => {
    if (!guide.helpSeen) setHelp(true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // An actionable toast stays up longer: 5s is enough to read a confirmation but
  // not to notice a link, decide, and reach it.
  const showToast = useCallback((message: string, kind: ToastKind = "success", action?: ToastAction) => {
    setToast({ message, kind, action });
    window.clearTimeout(toastTimer.current);
    toastTimer.current = window.setTimeout(() => setToast(null), action ? 10000 : 5000);
  }, []);

  const dismissToast = useCallback(() => {
    window.clearTimeout(toastTimer.current);
    setToast(null);
  }, []);

  const actions = useMemo<AppActions>(
    () => ({
      toast: showToast,
      openLauncher: (init?: LauncherInit) => setLauncher({ init: init ?? {} }),
      openShare: (name: string) => setShare(name),
      openHelp: () => setHelp(true),
      suspendLaunch: (draft: LaunchDraft) => {
        setPendingLaunch(draft);
        setLauncher(null);
        navigate({ name: "settings" });
      },
      pendingLaunch,
      resumeLaunch: () => {
        if (!pendingLaunch) return;
        setLauncher({ init: {}, draft: pendingLaunch });
        setPendingLaunch(null);
        navigate({ name: "runs" });
      },
    }),
    [showToast, pendingLaunch],
  );

  return (
    <AppProvider value={actions}>
      <div className="app">
        <Header page={page} />
        <div className="page">
          <div className="page-inner">{renderPage(page)}</div>
        </div>
      </div>

      {launcher && (
        <NewRunDialog init={launcher.init} draft={launcher.draft} onClose={() => setLauncher(null)} />
      )}
      {share !== null && <ShareDialog name={share} onClose={() => setShare(null)} />}
      {help && <QuickGuide onClose={() => setHelp(false)} />}
      <Toast toast={toast} onDismiss={dismissToast} />
    </AppProvider>
  );
}

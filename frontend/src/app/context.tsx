import { createContext, useContext } from "react";
import type { PipelineRun } from "../api/types";
import type { LaunchDraft } from "../lib/launch";

// Settings the New-run launcher opens with. All optional — an empty object
// opens it with the first preset preselected.
export interface LauncherInit {
  type?: "search" | "validation" | "both";
  presetId?: string;
  /** Re-run: the dialog opens with this run's parameters and config, not a preset's. */
  fromRun?: PipelineRun;
  collectionTag?: string;
  specificRepos?: string[];
  specificPrNumbers?: number[];
}

export type ToastKind = "success" | "warn" | "error";

/** A single follow-up the toast offers, e.g. opening the run that just started. */
export interface ToastAction {
  label: string;
  onClick: () => void;
}

export interface ToastMessage {
  message: string;
  kind: ToastKind;
  action?: ToastAction;
}

export interface AppActions {
  toast: (message: string, kind?: ToastKind, action?: ToastAction) => void;
  openLauncher: (init?: LauncherInit) => void;
  /** Behind FEATURES.sharing. */
  openShare: (name: string) => void;
  openHelp: () => void;
  /**
   * Parks a filled-in run form and sends the user to Settings — used when they
   * follow the "add tokens" link, so nothing they typed is thrown away.
   */
  suspendLaunch: (draft: LaunchDraft) => void;
  /** The parked form, for Settings to offer a way back. Null when nothing waits. */
  pendingLaunch: LaunchDraft | null;
  /** Reopens the launcher exactly as it was left. */
  resumeLaunch: () => void;
}

const AppContext = createContext<AppActions | null>(null);

export const AppProvider = AppContext.Provider;

export function useApp(): AppActions {
  const ctx = useContext(AppContext);
  if (!ctx) throw new Error("useApp must be used within AppProvider");
  return ctx;
}

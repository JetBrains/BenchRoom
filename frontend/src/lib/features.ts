// Pages and controls that are designed and wired up in the UI but have no
// backend behind them. They stay in the codebase — flip a flag here to bring
// one back once its endpoints exist. Everything guarded by a `false` flag is
// unreachable for users, so it never has to explain itself in the UI.
export interface Features {
  /** Share dialog (tag + password) for presets and datasets. */
  sharing: boolean;
  /** One launch that searches and then validates what it found. */
  searchThenValidation: boolean;
}

export const FEATURES: Features = {
  sharing: false,
  searchThenValidation: false,
};

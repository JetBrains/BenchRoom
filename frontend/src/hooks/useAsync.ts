import { useEffect, useRef, useState } from "react";

export interface AsyncState<T> {
  data: T | null;
  loading: boolean;
  error: string | null;
  reload: () => void;
}

/**
 * Runs an async loader on mount and exposes a manual `reload`. Optionally
 * re-runs on an interval (useful for polling run status).
 *
 * Each effect run is tagged with an `active` flag: when `deps` change (or the
 * component unmounts) the previous run is marked inactive, so a slow earlier
 * request can never overwrite the data of a newer one (avoids the classic
 * navigate-between-ids race).
 */
export function useAsync<T>(
  loader: () => Promise<T>,
  deps: unknown[] = [],
  pollMs?: number,
): AsyncState<T> {
  const [data, setData] = useState<T | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [tick, setTick] = useState(0);
  const loaderRef = useRef(loader);
  loaderRef.current = loader;

  useEffect(() => {
    let active = true;
    const run = (showSpinner: boolean) => {
      if (showSpinner) setLoading(true);
      loaderRef.current()
        .then((result) => {
          if (!active) return;
          setData(result);
          setError(null);
        })
        .catch((err: unknown) => {
          if (!active) return;
          setError(err instanceof Error ? err.message : String(err));
        })
        .finally(() => {
          if (active) setLoading(false);
        });
    };

    run(true);
    if (!pollMs) return () => {
      active = false;
    };
    const id = window.setInterval(() => run(false), pollMs);
    return () => {
      active = false;
      window.clearInterval(id);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick]);

  return { data, loading, error, reload: () => setTick((t) => t + 1) };
}

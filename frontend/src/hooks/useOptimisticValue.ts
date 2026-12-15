import { useEffect, useRef, useState } from "react";

export interface OptimisticValue<T> {
  /** The saved value, or the one being saved while its request is in flight. */
  value: T;
  saving: boolean;
  /** Resolves to whether the save stuck; on failure the shown value is back to [value]. */
  save: (next: T) => Promise<boolean>;
}

/**
 * Shows [save]'s argument straight away and goes back to the source value if [commit] rejects.
 *
 * After a successful commit the override stays until the source [value] changes, i.e. until the
 * caller's refetch brings the saved value in. Dropping it on success would flash the old value for
 * as long as that refetch takes.
 */
export function useOptimisticValue<T>(
  value: T,
  commit: (next: T) => Promise<unknown>,
  onError?: (err: unknown) => void,
): OptimisticValue<T> {
  const [override, setOverride] = useState<{ value: T } | null>(null);
  const [saving, setSaving] = useState(false);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  useEffect(() => setOverride(null), [value]);

  async function save(next: T): Promise<boolean> {
    setOverride({ value: next });
    setSaving(true);
    try {
      await commit(next);
      return true;
    } catch (err) {
      if (mounted.current) setOverride(null);
      onError?.(err);
      return false;
    } finally {
      if (mounted.current) setSaving(false);
    }
  }

  return { value: override ? override.value : value, saving, save };
}

import type { CSSProperties } from "react";
import { api } from "../api/client";
import { useApp } from "../app/context";
import { RUNS_CACHE_KEY, refreshCached } from "../lib/cache";
import { EditableText } from "./ui/EditableText";

/**
 * [onRenamed] should refetch whatever [tag] comes from: the new name stays on screen only until
 * [tag] changes. The cached runs list is refreshed here
 * because the Runs page shows dataset names from it.
 */
export function EditableDatasetName({
  collectionId,
  tag,
  onRenamed,
  as,
  className,
  style,
}: {
  collectionId: string;
  tag: string;
  onRenamed?: () => unknown;
  as?: "span" | "h1";
  className?: string;
  style?: CSSProperties;
}) {
  const { toast } = useApp();

  async function rename(newTag: string) {
    await api.updateCollectionTag(collectionId, { newTag });
    onRenamed?.();
    void refreshCached(RUNS_CACHE_KEY);
  }

  return (
    <EditableText
      value={tag}
      onSave={rename}
      onError={(err) => toast(err instanceof Error ? err.message : "Could not rename the dataset", "error")}
      label="Rename dataset"
      as={as}
      className={className}
      style={style}
    />
  );
}

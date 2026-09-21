import { useEffect, useState } from "react";
import { getFile } from "../data/api";
import type { FileContent } from "../data/types";
import CodeBlock, { type LineMarker } from "./CodeBlock";

/**
 * The panel a citation opens.
 *
 * This is the other half of the citation feature and the reason it is worth
 * anything: an answer that names `OwnerController.java:41-58` is a claim, and
 * this is where the claim gets checked. Without somewhere for the link to land,
 * citations are decoration.
 */
export interface ViewerTarget {
  path: string;
  startLine: number;
  endLine: number;
}

export default function FileViewer({
  repoId,
  target,
  onClose,
  markers,
}: {
  repoId: string;
  target: ViewerTarget | null;
  onClose: () => void;
  /**
   * Other findings in this file, marked in the gutter. One finding in isolation
   * says nothing about whether the file has a single problem or nine, and that
   * is usually the question the reader actually has.
   */
  markers?: LineMarker[];
}) {
  /**
   * One state object keyed by the path it describes.
   *
   * Loading is derived from "the loaded path is not the requested path" rather
   * than held as its own flag that the effect has to reset. That keeps the
   * effect free of synchronous setState - which would schedule a second render
   * before the first has painted - and removes the window where the previous
   * file is on screen while `loading` still says false.
   */
  const [loaded, setLoaded] = useState<{
    path: string;
    file?: FileContent;
    error?: string;
  } | null>(null);

  const path = target?.path;
  const loading = !!path && loaded?.path !== path;

  useEffect(() => {
    if (!path) return;
    let cancelled = false;

    getFile(repoId, path)
      .then((file) => {
        if (!cancelled) setLoaded({ path, file });
      })
      .catch((e: unknown) => {
        // A citation that will not open is worth saying out loud rather than
        // failing quietly: it is the visible edge of a wrong answer.
        if (!cancelled) setLoaded({ path, error: e instanceof Error ? e.message : String(e) });
      });

    return () => {
      cancelled = true;
    };
  }, [repoId, path]);

  const current = loaded?.path === path ? loaded : undefined;
  const file = current?.file;
  const error = current?.error;

  useEffect(() => {
    if (!target) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [target, onClose]);

  if (!target) return null;

  return (
    <aside
      role="dialog"
      aria-label={`Source of ${target.path}`}
      className="fixed inset-y-0 right-0 z-40 flex w-full max-w-2xl flex-col border-l border-line bg-surface shadow-2xl"
    >
      <header className="flex items-start justify-between gap-3 border-b border-line px-4 py-3">
        <div className="min-w-0">
          <p className="truncate font-mono text-[12.5px] text-ink" title={target.path}>
            {target.path}
          </p>
          <p className="mt-0.5 font-mono text-[11px] text-ink-faint">
            lines {target.startLine}
            {target.endLine !== target.startLine && `–${target.endLine}`}
            {file && ` of ${file.loc}`}
            {markers && markers.length > 1 && ` · ${markers.length} findings in this file`}
          </p>
        </div>
        <button
          type="button"
          onClick={onClose}
          aria-label="Close file viewer"
          className="rounded border border-line px-2 py-1 text-[11px] text-ink-muted transition-colors hover:border-line-strong hover:text-ink"
        >
          Esc
        </button>
      </header>

      <div className="min-h-0 flex-1 overflow-hidden p-3">
        {loading && <p className="px-1 text-[13px] text-ink-faint">Loading…</p>}

        {error && (
          <p role="alert" className="px-1 text-[13px] text-sev-critical">
            Could not open this file: {error}
          </p>
        )}

        {file && !loading && (
          <CodeBlock
            code={file.content}
            highlightRange={{ startLine: target.startLine, endLine: target.endLine }}
            markers={markers}
            className="h-full"
          />
        )}
      </div>
    </aside>
  );
}

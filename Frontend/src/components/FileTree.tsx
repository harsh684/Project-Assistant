import { useMemo, useState } from "react";
import type { RepoFile } from "../data/types";
import type { DirNode, FileNode, TreeNode } from "../lib/fileTree";
import { allDirPaths, buildTree } from "../lib/fileTree";
import { Tag } from "./ui";
import { cx } from "../lib/cx";

/**
 * A collapsible file tree for picking files, shaped like the repository.
 *
 * A flat list of every path is unreadable past a few dozen files: the
 * interesting part of a path is its tail, and the shared prefix that dominates
 * each row carries no information at all. The tree puts the shared prefix in one
 * place and lets it be skipped.
 */

/**
 * Two modes, because two pages want the same tree for different reasons.
 *
 * Passing `onToggle` gives tickable rows for picking files; passing `onOpen`
 * gives clickable rows for browsing them. One component rather than two, so the
 * chain collapsing, ordering and expansion behaviour cannot drift apart between
 * the pages that use it.
 */
export interface FileTreeProps {
  files: RepoFile[];

  /** Selection mode. */
  selected?: string[];
  onToggle?: (path: string) => void;
  /** Files beyond this many are shown but cannot be ticked. */
  maxSelected?: number;

  /** Navigation mode. */
  onOpen?: (file: RepoFile) => void;

  /**
   * Force every directory open.
   *
   * Used while a filter is active: a filter over a collapsed tree hides the
   * matches it just found, which makes the filter useless.
   */
  autoExpand?: boolean;
}

export default function FileTree({
  files,
  selected = [],
  onToggle,
  maxSelected = Number.MAX_SAFE_INTEGER,
  onOpen,
  autoExpand = false,
}: FileTreeProps) {
  const tree = useMemo(() => buildTree(files), [files]);
  const [expanded, setExpanded] = useState<Set<string>>(new Set());

  const atLimit = selected.length >= maxSelected;
  const allExpanded = useMemo(() => allDirPaths(tree), [tree]);
  const isFullyExpanded = expanded.size >= allExpanded.length && allExpanded.length > 0;

  // Derived rather than synced into state: while autoExpand holds, everything
  // is open and a stale collapsed set cannot leak through underneath it.
  const openDirs = autoExpand ? new Set(allExpanded) : expanded;

  function toggleDir(path: string) {
    setExpanded((prev) => {
      const next = new Set(prev);
      if (!next.delete(path)) next.add(path);
      return next;
    });
  }

  function renderNodes(nodes: TreeNode[], depth: number) {
    return nodes.map((node) =>
      node.kind === "dir"
        ? renderDir(node, depth)
        : renderFile(node, depth),
    );
  }

  function renderDir(node: DirNode, depth: number) {
    const open = openDirs.has(node.path);
    // Selections hidden inside a collapsed folder are easy to lose track of
    // when only two are allowed, so the row says how many are in there.
    const selectedInside = selected.filter((p) => p.startsWith(`${node.path}/`)).length;

    return (
      <li key={node.path}>
        <button
          type="button"
          onClick={() => toggleDir(node.path)}
          aria-expanded={open}
          style={{ paddingLeft: depth * 14 + 12 }}
          className="flex w-full items-center gap-2 py-1.5 pr-3.5 text-left transition-colors hover:bg-raised/50 focus-visible:bg-raised/50 focus-visible:outline-none"
        >
          <span
            aria-hidden
            className={cx(
              "w-2 shrink-0 text-ink-faint transition-transform",
              open && "rotate-90",
            )}
          >
            ›
          </span>
          <span className="min-w-0 flex-1 truncate font-mono text-[13px] text-ink">
            {node.name}
          </span>
          {selectedInside > 0 && !open && (
            <span className="shrink-0 rounded bg-accent/15 px-1.5 font-mono text-[11px] text-accent">
              {selectedInside} selected
            </span>
          )}
          <span className="w-14 shrink-0 text-right font-mono text-[11px] text-ink-faint">
            {node.fileCount}
          </span>
        </button>

        {open && <ul>{renderNodes(node.children, depth + 1)}</ul>}
      </li>
    );
  }

  /** The part both modes share, so the two rows cannot drift visually. */
  function fileDetails(node: FileNode) {
    return (
      <>
        <span className="min-w-0 flex-1 truncate font-mono text-[13px] text-ink-muted">
          {node.name}
        </span>
        {node.file.isTest && <Tag className="hidden sm:inline-flex">test</Tag>}
        <Tag>{node.file.language}</Tag>
        <span className="w-14 shrink-0 text-right font-mono text-[11px] text-ink-faint">
          {node.file.loc} LOC
        </span>
      </>
    );
  }

  function renderFile(node: FileNode, depth: number) {
    const path = node.file.path;
    const padding = { paddingLeft: depth * 14 + 12 };

    if (onOpen) {
      return (
        <li key={path}>
          <button
            type="button"
            title={path}
            onClick={() => onOpen(node.file)}
            style={padding}
            className="flex w-full items-center gap-2 py-1.5 pr-3.5 text-left transition-colors hover:bg-raised/50 focus-visible:bg-raised/50 focus-visible:outline-none"
          >
            <span aria-hidden className="w-2 shrink-0" />
            <span
              className={cx(
                "size-1.5 shrink-0 rounded-full",
                node.file.isTest ? "bg-ok/60" : "bg-line-strong",
              )}
              title={node.file.isTest ? "Test file" : "Source file"}
            />
            {fileDetails(node)}
          </button>
        </li>
      );
    }

    const checked = selected.includes(path);
    const disabled = !checked && atLimit;

    return (
      <li key={path}>
        <label
          title={path}
          style={padding}
          className={cx(
            "flex cursor-pointer items-center gap-2 py-1.5 pr-3.5 transition-colors",
            checked ? "bg-raised" : "hover:bg-raised/50",
            disabled && "cursor-not-allowed opacity-35",
          )}
        >
          <span aria-hidden className="w-2 shrink-0" />
          <input
            type="checkbox"
            checked={checked}
            disabled={disabled}
            onChange={() => onToggle?.(path)}
            className="size-3.5 shrink-0 accent-accent"
          />
          {fileDetails(node)}
        </label>
      </li>
    );
  }

  return (
    <div>
      {/* Hidden while a filter forces everything open: a control that cannot
          change anything is worse than no control. */}
      {!autoExpand && (
        <div className="mb-2 flex justify-end">
          <button
            type="button"
            onClick={() => setExpanded(isFullyExpanded ? new Set() : new Set(allExpanded))}
            className="font-mono text-[11px] text-ink-faint underline decoration-line-strong underline-offset-2 transition-colors hover:text-ink"
          >
            {isFullyExpanded ? "collapse all" : "expand all"}
          </button>
        </div>
      )}

      <ul className="overflow-hidden rounded-xl border border-line bg-surface py-1">
        {renderNodes(tree, 0)}
      </ul>
    </div>
  );
}

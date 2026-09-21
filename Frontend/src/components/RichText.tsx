import type { ReactNode } from "react";

/**
 * Minimal inline formatter for **bold**, `code`, and file:line citations.
 *
 * Deliberately not a markdown library: the assistant's output uses a couple of
 * inline marks and paragraphs, and a dependency for that is weight this page
 * does not need. Swap in react-markdown if the answers start emitting tables.
 *
 * The citation pass is the part that matters. An answer saying
 * `OwnerController.java:41-58` becomes a button that opens that file at that
 * range, which is what turns a fluent answer into a checkable one.
 */

/** A repository-relative path followed by a line or a line range. */
const CITATION =
  /((?:[\w.+-]+\/)*[\w.+-]+\.[A-Za-z0-9]{1,12}):(\d{1,6})(?:\s*[-–]\s*(\d{1,6}))?/;

export interface CitationTarget {
  path: string;
  startLine: number;
  endLine: number;
}

function inline(
  text: string,
  keyPrefix: string,
  onCite?: (target: CitationTarget) => void,
): ReactNode[] {
  const parts = text.split(/(\*\*[^*]+\*\*|`[^`]+`)/g);
  return parts.map((part, i) => {
    const key = `${keyPrefix}-${i}`;
    if (part.startsWith("**") && part.endsWith("**")) {
      return (
        <strong key={key} className="font-semibold text-ink">
          {part.slice(2, -2)}
        </strong>
      );
    }
    if (part.startsWith("`") && part.endsWith("`")) {
      // A citation is as likely to be written inside backticks as outside, so
      // the inline-code branch has to look for one too.
      const inner = part.slice(1, -1);
      return (
        <code
          key={key}
          className="rounded border border-line bg-raised px-1 py-0.5 font-mono text-[12.5px] text-ink"
        >
          {onCite ? linkify(inner, key, onCite) : inner}
        </code>
      );
    }
    return <span key={key}>{onCite ? linkify(part, key, onCite) : part}</span>;
  });
}

function linkify(
  text: string,
  keyPrefix: string,
  onCite: (target: CitationTarget) => void,
): ReactNode[] {
  const nodes: ReactNode[] = [];
  let cursor = 0;

  // A fresh matcher per call. A shared /g regex carries lastIndex between calls
  // and silently skips matches in every other string it is used on.
  const matcher = new RegExp(CITATION.source, "g");
  let match: RegExpExecArray | null;

  while ((match = matcher.exec(text)) !== null) {
    const [whole, path, start, end] = match;
    if (match.index > cursor) nodes.push(text.slice(cursor, match.index));

    const startLine = Number(start);
    const target: CitationTarget = {
      path,
      startLine,
      endLine: end ? Number(end) : startLine,
    };

    nodes.push(
      <button
        key={`${keyPrefix}-cite-${match.index}`}
        type="button"
        onClick={() => onCite(target)}
        title={`Open ${path} at line ${startLine}`}
        className="rounded font-mono text-[12.5px] text-accent underline decoration-accent/40 underline-offset-2 transition-colors hover:decoration-accent focus-visible:ring-2 focus-visible:ring-accent focus-visible:outline-none"
      >
        {whole}
      </button>,
    );
    cursor = match.index + whole.length;
  }

  if (cursor < text.length) nodes.push(text.slice(cursor));
  return nodes;
}

export default function RichText({
  text,
  onCite,
}: {
  text: string;
  /** Omit to render citations as plain text, where there is nowhere to open them. */
  onCite?: (target: CitationTarget) => void;
}) {
  const paragraphs = text.split("\n\n");
  return (
    <div className="space-y-3">
      {paragraphs.map((p, i) => (
        <p key={i} className="text-sm leading-relaxed whitespace-pre-wrap text-ink-muted">
          {inline(p, `p${i}`, onCite)}
        </p>
      ))}
    </div>
  );
}

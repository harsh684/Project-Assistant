import { useEffect, useRef } from "react";
import { cx } from "../lib/cx";

/**
 * Line-numbered source with an optional highlighted range.
 *
 * `highlightRange` is what a citation opens onto, and the component scrolls that
 * range into view itself: landing at the top of a 900-line file with the cited
 * lines somewhere below is not meaningfully better than not opening the file at
 * all.
 */
/** A line worth marking in the gutter, with why. */
export interface LineMarker {
  line: number;
  severity: "critical" | "high" | "medium" | "low" | "info";
  title: string;
}

/** Worst first: a line carrying several findings takes the colour of the worst. */
const SEVERITY_RANK: LineMarker["severity"][] = ["critical", "high", "medium", "low", "info"];

const MARKER_TONE: Record<LineMarker["severity"], string> = {
  critical: "bg-sev-critical",
  high: "bg-sev-high",
  medium: "bg-sev-medium",
  low: "bg-sev-low",
  info: "bg-line-strong",
};

export default function CodeBlock({
  code,
  className,
  highlightLine,
  highlightRange,
  markers,
}: {
  code: string;
  className?: string;
  highlightLine?: number;
  highlightRange?: { startLine: number; endLine: number };
  /**
   * Findings to mark in the gutter. Seeing where else a file is flagged is
   * most of the value of opening it - a finding in isolation says nothing
   * about whether the file has one problem or nine.
   */
  markers?: LineMarker[];
}) {
  const lines = code.replace(/\n$/, "").split("\n");
  const containerRef = useRef<HTMLDivElement>(null);
  const anchorRef = useRef<HTMLDivElement>(null);

  const from = highlightRange?.startLine ?? highlightLine;
  const to = highlightRange?.endLine ?? highlightLine;

  // Several findings can land on one line; the worst decides the colour, and
  // every title goes in the tooltip so none is silently hidden.
  const markerByLine = new Map<number, LineMarker[]>();
  for (const marker of markers ?? []) {
    const existing = markerByLine.get(marker.line);
    if (existing) existing.push(marker);
    else markerByLine.set(marker.line, [marker]);
  }

  useEffect(() => {
    if (!anchorRef.current || !containerRef.current) return;
    // "center" rather than "start" so a couple of lines of context above the
    // cited range stay visible - the line before is often the one that explains it.
    anchorRef.current.scrollIntoView({ block: "center", behavior: "auto" });
  }, [from, to, code]);

  return (
    <div
      ref={containerRef}
      className={cx("overflow-auto rounded-lg border border-line bg-[#0b0b0e]", className)}
    >
      <pre className="min-w-max py-3 font-mono text-[12.5px] leading-[1.65]">
        <code>
          {lines.map((line, i) => {
            const n = i + 1;
            const hit = from !== undefined && to !== undefined && n >= from && n <= to;
            const onLine = markerByLine.get(n);
            const worst = onLine
              ? SEVERITY_RANK.find((severity) => onLine.some((m) => m.severity === severity))
              : undefined;
            return (
              <div
                key={i}
                ref={n === from ? anchorRef : undefined}
                className={cx("flex", hit && "bg-accent/[0.07] ring-1 ring-accent/20 ring-inset")}
                title={onLine?.map((m) => m.title).join("\n")}
              >
                <span
                  aria-hidden
                  className={cx(
                    "sticky left-0 w-0.5 shrink-0",
                    worst ? MARKER_TONE[worst] : "bg-transparent",
                  )}
                />
                <span className="sticky left-0.5 w-10 shrink-0 bg-[#0b0b0e] pr-3 text-right text-ink-faint select-none">
                  {n}
                </span>
                <span className="px-3 whitespace-pre text-ink-muted">{line || " "}</span>
              </div>
            );
          })}
        </code>
      </pre>
    </div>
  );
}

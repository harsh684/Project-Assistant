import { useCallback, useMemo, useState } from "react";
import { useParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getAnalysis, listFindings, startAnalysis } from "../data/api";
import type { Finding, FindingCategory, Severity } from "../data/types";
import FileViewer, { type ViewerTarget } from "../components/FileViewer";
import { Button, Card, EmptyState, Meter, SeverityBadge, Skeleton, Spinner, Tag } from "../components/ui";
import { cx } from "../lib/cx";

const SEVERITY_ORDER: Severity[] = ["critical", "high", "medium", "low", "info"];

const CATEGORY_ORDER: FindingCategory[] = [
  "security",
  "correctness",
  "performance",
  "maintainability",
  "style",
];

/** How long to wait between polls while a run is in flight. */
const POLL_MS = 2500;

function CategoryChip({
  label,
  count,
  active,
  onClick,
}: {
  label: string;
  count: number;
  active: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      // A category with nothing in it is shown but not selectable: its absence
      // is information, and hiding it would make the set of categories look
      // like it changes between runs.
      disabled={count === 0}
      aria-pressed={active}
      className={cx(
        "rounded-md border px-2 py-1 font-mono text-[11px] transition-colors",
        active
          ? "border-accent/40 bg-accent/10 text-ink"
          : "border-line bg-surface text-ink-muted hover:border-line-strong hover:text-ink",
        count === 0 && "cursor-not-allowed opacity-35 hover:border-line hover:text-ink-muted",
      )}
    >
      {label}
      <span className="ml-1.5 text-ink-faint">{count}</span>
    </button>
  );
}

function FindingRow({
  finding,
  onOpen,
}: {
  finding: Finding;
  onOpen: (target: ViewerTarget) => void;
}) {
  const [open, setOpen] = useState(false);
  return (
    <div>
      <button
        onClick={() => setOpen((v) => !v)}
        aria-expanded={open}
        className="flex w-full items-start gap-3 px-3.5 py-3 text-left transition-colors hover:bg-raised/50"
      >
        <span className="pt-0.5">
          <SeverityBadge severity={finding.severity} />
        </span>
        <span className="min-w-0 flex-1">
          <span className="block text-[13px] leading-snug text-ink">{finding.title}</span>
          <span className="mt-1 block truncate font-mono text-[11px] text-ink-faint">
            {finding.path}:{finding.line}
          </span>
        </span>
        {/* Category on the collapsed row, not only in the expanded detail:
            what kind of problem it is is the first thing a reader triages on,
            and opening every row to find out defeats the list. */}
        <Tag className="mt-0.5">{finding.category}</Tag>
        <Tag className="mt-0.5 hidden sm:inline-flex">{finding.source}</Tag>
        <span
          className={cx(
            "mt-1 shrink-0 text-ink-faint transition-transform",
            open && "rotate-90",
          )}
          aria-hidden="true"
        >
          ›
        </span>
      </button>

      {open && (
        <div className="animate-rise space-y-3 border-t border-line bg-[#0b0b0e] px-3.5 py-3.5">
          <div>
            <p className="font-mono text-[11px] tracking-wider text-ink-faint uppercase">
              What it found
            </p>
            <p className="mt-1.5 text-[13px] leading-relaxed text-ink-muted">
              {finding.description}
            </p>
          </div>
          <div>
            <p className="font-mono text-[11px] tracking-wider text-ink-faint uppercase">
              Suggested fix
            </p>
            <p className="mt-1.5 text-[13px] leading-relaxed text-ink-muted">
              {finding.suggestion}
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2 pt-0.5">
            <Tag>{finding.category}</Tag>
            <Tag>{finding.source}</Tag>
            {/* A finding is only evidence if it opens where it says it does,
                so no link at all is offered when the file is not indexed. */}
            {finding.openable === false ? (
              <span className="font-mono text-[11px] text-ink-faint">{finding.path}</span>
            ) : (
              <button
                type="button"
                onClick={() =>
                  onOpen({ path: finding.path, startLine: finding.line, endLine: finding.line })
                }
                className="rounded font-mono text-[11px] text-accent underline decoration-accent/40 underline-offset-2 transition-colors hover:decoration-accent"
              >
                open {finding.path.split("/").pop()}:{finding.line}
              </button>
            )}
          </div>
        </div>
      )}
    </div>
  );
}

export default function QualityPage() {
  const { repoId = "" } = useParams();
  const [filter, setFilter] = useState<Severity | "all">("all");
  const [categoryFilter, setCategoryFilter] = useState<FindingCategory | "all">("all");
  const [viewing, setViewing] = useState<ViewerTarget | null>(null);
  const queryClient = useQueryClient();

  const openFinding = useCallback((target: ViewerTarget) => setViewing(target), []);

  /**
   * The run that was current when Run was pressed, or null when we are not
   * waiting on anything.
   *
   * "Is an analysis in progress" cannot be read from the summary alone. Between
   * queueing the job and the worker creating its row, the server still reports
   * the *previous* run - or 204, if there has never been one - so a poll
   * conditioned on `status === "RUNNING"` never starts. The page then sits on
   * stale data until something else happens to refetch it, which is why
   * switching tabs appeared to fix it: that is refetch-on-focus, not the poll.
   */
  const [awaitingAfterRun, setAwaitingAfterRun] = useState<number | null>(null);

  const analysis = useQuery({
    queryKey: ["analysis", repoId],
    queryFn: () => getAnalysis(repoId),
    refetchInterval: (query) => {
      const current = query.state.data;
      // A run we can see in progress.
      if (current?.status === "RUNNING") return POLL_MS;
      // Or one we started that has not produced a row yet, so the server is
      // still answering with the previous run - or with nothing at all.
      if (awaitingAfterRun !== null && (!current || current.id === awaitingAfterRun)) {
        return POLL_MS;
      }
      return false;
    },
  });

  const completedRunId = analysis.data?.status === "COMPLETE" ? analysis.data.id : null;

  const findings = useQuery({
    // The run id is part of the key, so a newly completed run is a different
    // query and refetches on its own. No invalidation to remember, and no way
    // for the list to keep showing the previous run's findings.
    queryKey: ["findings", repoId, completedRunId],
    queryFn: () => listFindings(repoId),
    enabled: completedRunId !== null,
  });

  const run = useMutation({
    mutationFn: () => startAnalysis(repoId),
    onSuccess: () => {
      setAwaitingAfterRun(analysis.data?.id ?? 0);
      void queryClient.invalidateQueries({ queryKey: ["analysis", repoId] });
    },
  });

  const runButton = (
    <Button variant="primary" disabled={run.isPending} onClick={() => run.mutate()}>
      {run.isPending && <Spinner />}
      {run.isPending ? "Starting…" : analysis.data ? "Re-run analysis" : "Run analysis"}
    </Button>
  );

  const visible = useMemo(
    () =>
      (findings.data ?? []).filter(
        (f) =>
          (filter === "all" || f.severity === filter) &&
          (categoryFilter === "all" || f.category === categoryFilter),
      ),
    [findings.data, filter, categoryFilter],
  );

  const filtered = filter !== "all" || categoryFilter !== "all";

  /**
   * Category counts, derived from the findings rather than the summary.
   *
   * The sub-scores carry counts too, but those are for the whole run; these
   * have to agree with the list directly beneath them, and deriving them from
   * the same array is the only way to guarantee that.
   */
  const categoryCounts = useMemo(() => {
    const counts = new Map<FindingCategory, number>();
    for (const finding of findings.data ?? []) {
      counts.set(finding.category, (counts.get(finding.category) ?? 0) + 1);
    }
    return counts;
  }, [findings.data]);

  // Every finding in the open file, not just the one clicked - and unfiltered,
  // because a severity filter is about the list, not about what is in the file.
  const markersForOpenFile = useMemo(
    () =>
      viewing
        ? (findings.data ?? [])
            .filter((f) => f.path === viewing.path)
            .map((f) => ({ line: f.line, severity: f.severity, title: f.title }))
        : undefined,
    [findings.data, viewing],
  );

  if (analysis.isLoading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-40 rounded-xl" />
        <Skeleton className="h-96 rounded-xl" />
      </div>
    );
  }

  if (!analysis.data) {
    return (
      <div>
        <EmptyState
          title="No analysis yet"
          body="Linters and scanners run first, then Claude reviews the hottest files alongside what they found. Takes a minute or two."
        />
        <div className="mt-5 flex justify-center">{runButton}</div>
        {run.isError && (
          <p role="alert" className="mt-3 text-center text-[13px] text-sev-critical">
            {run.error instanceof Error ? run.error.message : "Could not start the analysis."}
          </p>
        )}
      </div>
    );
  }

  if (analysis.data.status === "RUNNING") {
    return (
      <EmptyState
        title="Analysis in progress"
        body="Static analysis runs five tools in parallel, then the model reviews the files that rank highest on complexity multiplied by recent churn. This page updates itself."
      />
    );
  }

  if (analysis.data.status === "FAILED") {
    return (
      <div>
        <EmptyState
          title="Analysis failed"
          body={analysis.data.errorMessage ?? "The run did not complete."}
        />
        <div className="mt-5 flex justify-center">{runButton}</div>
      </div>
    );
  }

  const { subScores, counts, filesScanned, durationMs, toolsRun, llmPassRan } = analysis.data;
  // A COMPLETE run always carries a score, but the type allows null for the
  // RUNNING case above; 0 would read as a verdict, so show the absence instead.
  const healthScore = analysis.data.healthScore;

  return (
    <div>
      <div className="grid gap-4 lg:grid-cols-[minmax(0,1fr)_260px]">
        <Card className="p-5">
          <div className="flex items-baseline justify-between gap-4">
            <div>
              <p className="font-mono text-[11px] tracking-wider text-ink-faint uppercase">
                Health score
              </p>
              <p
                className={cx(
                  "mt-1 font-mono text-4xl leading-none",
                  healthScore === null
                    ? "text-ink-faint"
                    : healthScore >= 75
                      ? "text-ok"
                      : healthScore >= 60
                        ? "text-sev-medium"
                        : "text-sev-high",
                )}
              >
                {healthScore ?? "—"}
              </p>
            </div>
            <div className="text-right">
              <p className="font-mono text-[11px] leading-relaxed text-ink-faint">
                {filesScanned ?? "—"} files
                <br />
                {durationMs === null ? "—" : `${(durationMs / 1000).toFixed(0)}s`}
              </p>
              <div className="mt-2">{runButton}</div>
            </div>
          </div>

          {/* Sub-scores are always shown. A bare composite number is not
              actionable - the reader needs to know which axis pulled it down. */}
          <div className="mt-5 grid gap-3 border-t border-line pt-4 sm:grid-cols-2">
            {subScores.map((s) => (
              <Meter
                key={s.label}
                label={`${s.label} (${s.findingCount})`}
                value={s.value}
                tone="score"
              />
            ))}
          </div>

          {/* What actually ran. "The security scanner found nothing" and "the
              security scanner did not run" otherwise produce identical reports. */}
          <div className="mt-4 flex flex-wrap items-center gap-1.5 border-t border-line pt-3">
            {toolsRun.map((tool) => (
              <Tag key={tool}>{tool}</Tag>
            ))}
            {!llmPassRan && (
              <span className="font-mono text-[11px] text-sev-medium">
                model review did not run
              </span>
            )}
          </div>
        </Card>

        <Card className="p-5">
          <p className="font-mono text-[11px] tracking-wider text-ink-faint uppercase">
            By severity
          </p>
          <ul className="mt-3 space-y-2">
            {SEVERITY_ORDER.map((sev) => (
              <li key={sev}>
                <button
                  onClick={() => setFilter(filter === sev ? "all" : sev)}
                  className={cx(
                    "flex w-full items-center justify-between rounded-lg px-2 py-1.5 transition-colors",
                    filter === sev ? "bg-raised" : "hover:bg-raised/60",
                  )}
                >
                  <SeverityBadge severity={sev} />
                  <span className="font-mono text-sm text-ink">{counts[sev]}</span>
                </button>
              </li>
            ))}
          </ul>
        </Card>
      </div>

      <div className="mt-7 flex items-center justify-between gap-3">
        <h2 className="text-base font-medium tracking-tight text-ink">
          Findings
          <span className="ml-2 font-mono text-[13px] font-normal text-ink-faint">
            {/* Both counts when filtered, so a short list never reads as a
                small problem when it is really a narrow view of a large one. */}
            {filtered ? `${visible.length} of ${findings.data?.length ?? 0}` : visible.length}
          </span>
        </h2>
        {filtered && (
          <button
            onClick={() => {
              setFilter("all");
              setCategoryFilter("all");
            }}
            className="font-mono text-[11px] text-ink-muted transition-colors hover:text-ink"
          >
            clear filters ✕
          </button>
        )}
      </div>

      {/* Category sits with the list it filters rather than in the sidebar:
          severity is a property of the run, category is how you read the list. */}
      <div className="mt-3 flex flex-wrap items-center gap-1.5">
        <span className="mr-1 font-mono text-[11px] tracking-wider text-ink-faint uppercase">
          Category
        </span>
        <CategoryChip
          label="all"
          count={findings.data?.length ?? 0}
          active={categoryFilter === "all"}
          onClick={() => setCategoryFilter("all")}
        />
        {CATEGORY_ORDER.map((category) => (
          <CategoryChip
            key={category}
            label={category}
            count={categoryCounts.get(category) ?? 0}
            active={categoryFilter === category}
            onClick={() =>
              setCategoryFilter(categoryFilter === category ? "all" : category)
            }
          />
        ))}
      </div>

      {findings.isLoading ? (
        <Skeleton className="mt-3 h-64 rounded-xl" />
      ) : visible.length === 0 ? (
        <div className="mt-3">
          <EmptyState
            title={filtered ? "Nothing matches these filters" : "No findings"}
            body={
              filtered
                ? "Try another severity or category, or clear the filters."
                : "The tools and the model both came back empty. That is a real result, not a missing one."
            }
          />
        </div>
      ) : (
        <Card className="mt-3 divide-y divide-line overflow-hidden">
          {visible.map((f) => (
            <FindingRow key={f.id} finding={f} onOpen={openFinding} />
          ))}
        </Card>
      )}

      <FileViewer
        repoId={repoId}
        target={viewing}
        onClose={() => setViewing(null)}
        markers={markersForOpenFile}
      />
    </div>
  );
}
